"""Friend sharing (friends.py) on the in-memory store with a hand-moved clock."""

from datetime import datetime, timedelta, timezone
import json
import logging

from fastapi import FastAPI
from fastapi.testclient import TestClient
import pytest

from app.access_log import AccessLogMiddleware
from app.friends import (
    CODE_ALPHABET, SIGNUP_LIMIT, Friends, MemoryFriendStore, PostgresFriendStore, StoreUnavailable, router,
)


class Clock:
    def __init__(self):
        self.now = datetime(2026, 10, 1, 12, 0, tzinfo=timezone.utc)

    def __call__(self):
        return self.now

    def advance(self, **kwargs):
        self.now += timedelta(**kwargs)


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def client(clock):
    app = FastAPI()
    app.include_router(router)
    app.state.friends = Friends(MemoryFriendStore(clock), clock)
    app.add_middleware(AccessLogMiddleware, salt="test")
    return TestClient(app)


def auth(user):
    return {"Authorization": f"Bearer {user['token']}"}


def signup(client, nickname="민지", ip="198.51.100.1"):
    response = client.post("/api/friends/me", json={"nickname": nickname}, headers={"CF-Connecting-IP": ip})
    assert response.status_code == 201, response.text
    return response.json()


def befriend(client, a, b):
    sent = client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()
    incoming = client.get("/api/friends/requests", headers=auth(b)).json()["incoming"]
    request_id = next(r["id"] for r in incoming if r["user_id"] == a["user_id"])
    assert client.post(f"/api/friends/requests/{request_id}/accept", headers=auth(b)).status_code == 200
    return sent


def share(client, user, lat=36.628, lon=127.456, minutes=30):
    body = {"lat": lat, "lon": lon, "accuracy_m": 12.0}
    if minutes is not None:
        body["share_minutes"] = minutes
    return client.put("/api/friends/location", headers=auth(user), json=body)


def friends_of(client, user):
    response = client.get("/api/friends", headers=auth(user))
    assert response.status_code == 200
    return {f["nickname"]: f for f in response.json()["friends"]}


def test_without_database_every_endpoint_is_503():
    app = FastAPI()
    app.include_router(router)
    app.state.friends = None
    client = TestClient(app)
    assert client.post("/api/friends/me", json={"nickname": "a"}).status_code == 503
    assert client.get("/api/friends", headers={"Authorization": "Bearer x"}).status_code == 503


def test_signup_returns_token_once_and_code(client):
    me = signup(client, "  민지  ")
    assert me["nickname"] == "민지"
    assert len(me["code"]) == 6 and set(me["code"]) <= set(CODE_ALPHABET)
    assert len(me["token"]) >= 40
    got = client.get("/api/friends/me", headers=auth(me)).json()
    assert got == {"user_id": me["user_id"], "nickname": "민지", "code": me["code"]}
    assert "token" not in got


@pytest.mark.parametrize("nickname", ["", "   ", "가" * 21, "a\u0000b"])
def test_bad_nicknames_are_refused(client, nickname):
    assert client.post("/api/friends/me", json={"nickname": nickname}).status_code == 422


def test_auth_is_required(client):
    assert client.get("/api/friends/me").status_code == 401
    assert client.get("/api/friends/me", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_rename_and_new_code(client):
    me = signup(client)
    assert client.patch("/api/friends/me", json={"nickname": "새 이름"}, headers=auth(me)).json()["nickname"] == "새 이름"
    renewed = client.post("/api/friends/me/code", headers=auth(me)).json()
    assert renewed["code"] != me["code"]
    other = signup(client, "철수", ip="198.51.100.2")
    # The old code no longer finds anyone.
    assert client.post("/api/friends/requests", json={"code": me["code"]}, headers=auth(other)).status_code == 404
    assert client.post("/api/friends/requests", json={"code": renewed["code"].lower()}, headers=auth(other)).status_code == 200


def test_mutual_acceptance(client):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    sent = client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()
    assert sent["status"] == "pending"
    # Asking twice keeps one request.
    again = client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()
    assert again["request_id"] == sent["request_id"]
    assert friends_of(client, a) == {} and friends_of(client, b) == {}
    lists = client.get("/api/friends/requests", headers=auth(b)).json()
    assert [r["nickname"] for r in lists["incoming"]] == ["A"] and lists["outgoing"] == []
    assert [r["nickname"] for r in client.get("/api/friends/requests", headers=auth(a)).json()["outgoing"]] == ["B"]
    # The sender cannot accept their own request.
    assert client.post(f"/api/friends/requests/{sent['request_id']}/accept", headers=auth(a)).status_code == 404
    assert client.post(f"/api/friends/requests/{sent['request_id']}/accept", headers=auth(b)).status_code == 200
    assert set(friends_of(client, a)) == {"B"} and set(friends_of(client, b)) == {"A"}
    assert client.get("/api/friends/requests", headers=auth(b)).json() == {"incoming": [], "outgoing": []}
    assert client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()["status"] == "already_friends"


def test_asking_back_accepts(client):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a))
    assert client.post("/api/friends/requests", json={"code": a["code"]}, headers=auth(b)).json()["status"] == "accepted"
    assert set(friends_of(client, a)) == {"B"}


def test_own_code_and_unknown_code(client):
    a = signup(client)
    assert client.post("/api/friends/requests", json={"code": a["code"]}, headers=auth(a)).status_code == 400
    assert client.post("/api/friends/requests", json={"code": "ZZZZZZ"}, headers=auth(a)).status_code == 404


def test_decline_and_withdraw(client):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    rid = client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()["request_id"]
    third = signup(client, "C", ip="198.51.100.3")
    assert client.post(f"/api/friends/requests/{rid}/decline", headers=auth(third)).status_code == 404
    assert client.post(f"/api/friends/requests/{rid}/decline", headers=auth(b)).status_code == 204
    assert client.get("/api/friends/requests", headers=auth(a)).json()["outgoing"] == []
    rid = client.post("/api/friends/requests", json={"code": b["code"]}, headers=auth(a)).json()["request_id"]
    assert client.delete(f"/api/friends/requests/{rid}", headers=auth(a)).status_code == 204
    assert client.get("/api/friends/requests", headers=auth(b)).json()["incoming"] == []


def test_unfriend_is_both_ways(client):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    befriend(client, a, b)
    assert client.delete(f"/api/friends/{b['user_id']}", headers=auth(a)).status_code == 204
    assert friends_of(client, a) == {} and friends_of(client, b) == {}
    assert client.delete("/api/friends/not-a-uuid", headers=auth(a)).status_code == 404


def test_location_only_for_friends_and_only_while_fresh(client, clock):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    stranger = signup(client, "C", ip="198.51.100.3")
    befriend(client, a, b)
    assert friends_of(client, b)["A"]["location"] is None
    shared = share(client, a).json()
    assert shared["sharing_until"] == "2026-10-01T12:30:00+00:00"
    seen = friends_of(client, b)["A"]
    assert seen["location"] == {"lat": 36.628, "lon": 127.456, "accuracy_m": 12.0, "updated_at": "2026-10-01T12:00:00+00:00"}
    assert seen["sharing_until"] == "2026-10-01T12:30:00+00:00"
    assert client.get("/api/friends", headers=auth(a)).json()["me"]["sharing_until"] == "2026-10-01T12:30:00+00:00"
    assert friends_of(client, stranger) == {}
    # No update for 10 minutes: gone.
    clock.advance(minutes=10)
    assert friends_of(client, b)["A"]["location"] is None


def test_location_rate_limit_and_share_end(client, clock):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    befriend(client, a, b)
    assert share(client, a).status_code == 200
    clock.advance(seconds=5)
    limited = share(client, a)
    assert limited.status_code == 429 and limited.headers["Retry-After"] == "10"
    # Updates keep the end of the share where it was.
    for _ in range(5):
        clock.advance(minutes=5)
        assert share(client, a).json()["sharing_until"] == "2026-10-01T12:30:00+00:00"
    clock.advance(minutes=5)
    assert friends_of(client, b)["A"]["location"] is None  # 12:30:05: the share has ended


def test_share_without_minutes_has_no_fixed_end(client, clock):
    """The app's on/off switch: no share_minutes, so the share lasts as long as
    the phone keeps sending and ends 10 minutes after the last update."""
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    befriend(client, a, b)
    first = share(client, a, minutes=None)
    assert first.status_code == 200
    assert first.json() == {"sharing_until": "2026-10-01T12:10:00+00:00", "expires_at": "2026-10-01T12:10:00+00:00"}
    clock.advance(seconds=5)
    assert share(client, a, minutes=None).status_code == 429
    # Updates (the app sends every 30 s; 5 min steps here) keep it going past any old duration.
    for _ in range(4 * 12):
        clock.advance(minutes=5)
        assert share(client, a, minutes=None).status_code == 200
    now = clock()
    seen = friends_of(client, b)["A"]
    assert seen["location"]["updated_at"] == now.isoformat(timespec="seconds")
    until = (now + timedelta(minutes=10)).isoformat(timespec="seconds")
    assert seen["sharing_until"] == until
    assert client.get("/api/friends", headers=auth(a)).json()["me"]["sharing_until"] == until
    # The phone stops sending (app in the background): gone 10 minutes later.
    clock.advance(minutes=9, seconds=59)
    assert friends_of(client, b)["A"]["location"] is not None
    clock.advance(seconds=1)
    assert friends_of(client, b)["A"]["location"] is None
    assert client.get("/api/friends", headers=auth(a)).json()["me"]["sharing_until"] is None


def test_switching_between_fixed_and_open_shares(client, clock):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    befriend(client, a, b)
    assert share(client, a, minutes=30).json()["sharing_until"] == "2026-10-01T12:30:00+00:00"
    clock.advance(seconds=1)
    # A newer app build drops the duration: the share becomes open-ended.
    assert share(client, a, minutes=None).json()["sharing_until"] == "2026-10-01T12:10:01+00:00"
    clock.advance(seconds=1)
    assert share(client, a, minutes=60).json()["sharing_until"] == "2026-10-01T13:00:02+00:00"


def test_stop_and_delete_drop_the_location(client, clock):
    a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
    befriend(client, a, b)
    share(client, a, minutes=60)
    assert client.delete("/api/friends/location", headers=auth(a)).status_code == 204
    assert friends_of(client, b)["A"]["location"] is None
    clock.advance(seconds=1)
    assert share(client, a, minutes=180).json()["sharing_until"] == "2026-10-01T15:00:01+00:00"
    assert client.delete("/api/friends/me", headers=auth(a)).status_code == 204
    assert friends_of(client, b) == {}
    assert client.get("/api/friends/me", headers=auth(a)).status_code == 401
    assert client.get("/api/friends/requests", headers=auth(b)).json() == {"incoming": [], "outgoing": []}


def test_location_body_is_checked(client):
    a = signup(client)
    bad = {"lat": 36.6, "lon": 127.4, "accuracy_m": 5, "share_minutes": 45}
    assert client.put("/api/friends/location", json=bad, headers=auth(a)).status_code == 422
    bad = {"lat": 136.6, "lon": 127.4, "accuracy_m": 5, "share_minutes": 30}
    assert client.put("/api/friends/location", json=bad, headers=auth(a)).status_code == 422


def test_request_and_signup_rate_limits(client):
    a = signup(client, "A")
    statuses = [client.post("/api/friends/requests", json={"code": "ZZZZZZ"}, headers=auth(a)).status_code
                for _ in range(11)]
    assert statuses[-1] == 429 and 429 not in statuses[:10]
    for i in range(SIGNUP_LIMIT):
        signup(client, f"S{i}", ip="203.0.113.9")
    assert client.post("/api/friends/me", json={"nickname": "x"}, headers={"CF-Connecting-IP": "203.0.113.9"}).status_code == 429


def test_access_log_has_no_ids_tokens_or_positions(client, caplog):
    logger = logging.getLogger("app.access")
    logger.addHandler(caplog.handler)
    try:
        a, b = signup(client, "A"), signup(client, "B", ip="198.51.100.2")
        befriend(client, a, b)
        share(client, a, lat=36.62579030907297, lon=127.46038101502052)
        client.get("/api/friends?lat=36.62579030907297", headers=auth(b))
        client.delete(f"/api/friends/{b['user_id']}", headers=auth(a))
    finally:
        logger.removeHandler(caplog.handler)
    lines = [r.getMessage() for r in caplog.records if r.name == "app.access"]
    assert lines
    text = "\n".join(lines)
    for secret in (a["token"], b["token"], a["user_id"], b["user_id"], a["code"], b["code"], "36.62", "127.46"):
        assert secret not in text
    paths = {json.loads(line)["path"] for line in lines}
    assert "/api/friends/*" in paths and "/api/friends/requests/*/accept" in paths
    assert all(json.loads(line)["query"] == {} for line in lines)


class DownStore(MemoryFriendStore):
    def user_by_token(self, token_hash):
        raise StoreUnavailable

    def create_user(self, nickname, token_hash, code):
        raise StoreUnavailable


def test_database_down_is_503_not_500(clock, caplog):
    app = FastAPI()
    app.include_router(router)
    app.state.friends = Friends(DownStore(clock), clock)
    client = TestClient(app, raise_server_exceptions=False)
    put = client.put("/api/friends/location", headers={"Authorization": "Bearer secret-token"},
                     json={"lat": 36.6282, "lon": 127.4567, "accuracy_m": 5, "share_minutes": 30})
    assert put.status_code == 503 and put.json() == {"detail": "friends_unavailable"}
    assert client.post("/api/friends/me", json={"nickname": "a"}).status_code == 503
    assert "secret-token" not in caplog.text and "36.6282" not in caplog.text


@pytest.fixture
def pg_client(clock):
    """The same API on a real Postgres: set FRIENDS_TEST_DATABASE_URL to a throwaway database."""
    import os

    url = os.getenv("FRIENDS_TEST_DATABASE_URL")
    if not url:
        pytest.skip("FRIENDS_TEST_DATABASE_URL is not set")
    psycopg = pytest.importorskip("psycopg")
    with psycopg.connect(url) as connection:
        connection.execute("DROP TABLE IF EXISTS friendships, friend_requests, friend_users")
    app = FastAPI()
    app.include_router(router)
    app.state.friends = Friends(PostgresFriendStore(url), clock)
    return TestClient(app)


def test_postgres_end_to_end(pg_client):
    client = pg_client
    a, b, c = signup(client, "A"), signup(client, "B", ip="198.51.100.2"), signup(client, "C", ip="198.51.100.3")
    assert befriend(client, a, b)["status"] == "pending"
    # Asking back is accepting, on the database too.
    assert client.post("/api/friends/requests", json={"code": a["code"].lower()}, headers=auth(c)).json()["status"] == "pending"
    assert client.post("/api/friends/requests", json={"code": c["code"]}, headers=auth(a)).json()["status"] == "accepted"
    assert set(friends_of(client, a)) == {"B", "C"}
    assert share(client, b).status_code == 200
    assert friends_of(client, a)["B"]["location"]["lat"] == 36.628
    seen_by_c = friends_of(client, c)
    assert set(seen_by_c) == {"A"} and seen_by_c["A"]["location"] is None
    assert client.patch("/api/friends/me", json={"nickname": "B2"}, headers=auth(b)).status_code == 200
    renewed = client.post("/api/friends/me/code", headers=auth(b)).json()["code"]
    assert renewed != b["code"] and client.get("/api/friends/me", headers=auth(b)).json()["code"] == renewed
    assert client.delete(f"/api/friends/{b['user_id']}", headers=auth(a)).status_code == 204
    assert "B2" not in friends_of(client, a)
    request = client.post("/api/friends/requests", json={"code": renewed}, headers=auth(c)).json()
    assert client.post(f"/api/friends/requests/{request['request_id']}/decline", headers=auth(b)).status_code == 204
    assert client.get("/api/friends/requests", headers=auth(b)).json() == {"incoming": [], "outgoing": []}
    assert client.delete("/api/friends/me", headers=auth(a)).status_code == 204
    assert client.get("/api/friends/me", headers=auth(a)).status_code == 401
    assert friends_of(client, c) == {}
