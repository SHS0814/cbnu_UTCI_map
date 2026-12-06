"""Optional friend location sharing (opt-in from the app's 친구 tab).

Who is friends with whom lives in Postgres (three small tables, created at
start-up like the sensor tables); without ``DATABASE_URL`` every endpoint
answers 503 and the rest of the API is untouched.

Positions are never written anywhere: only each user's latest one is kept in
this process's memory, and it is dropped 10 minutes after its last update
(so a share without a fixed end stops by itself once the phone stops sending),
at the end of a chosen sharing time (older app builds), on ``DELETE /api/friends/location``, or
with the account. A restart forgets them all. The access log (access_log.py)
keeps no query or ids for these paths; tokens travel in the Authorization
header, which is never logged, and only their SHA-256 is stored.

Auth: ``POST /api/friends/me`` returns a random token once; every other call
sends ``Authorization: Bearer <token>``.
"""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import hashlib
import logging
import secrets
import threading
from typing import Callable, Literal, Protocol
import uuid

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from fastapi.responses import JSONResponse
from fastapi.routing import APIRoute
from pydantic import BaseModel, Field, field_validator

logger = logging.getLogger(__name__)

# No 0/O, 1/I/L: a code read out loud or typed from a screenshot stays unambiguous.
CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
CODE_LENGTH = 6
NICKNAME_MAX = 20
SHARE_MINUTES = (30, 60, 180)
FRESH_FOR = timedelta(minutes=10)
LOCATION_MIN_INTERVAL = timedelta(seconds=15)
# Friend requests and new codes: per user, in a sliding window.
ACTION_LIMIT = 10
ACTION_WINDOW = timedelta(minutes=10)
# New IDs: per client address (hashed in memory only), in a sliding window.
# Generous, since a campus Wi-Fi or a carrier NAT puts many phones behind one address.
SIGNUP_LIMIT = 30
SIGNUP_WINDOW = timedelta(minutes=10)

Clock = Callable[[], datetime]


def utc_now() -> datetime:
    return datetime.now(timezone.utc)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def new_code() -> str:
    return "".join(secrets.choice(CODE_ALPHABET) for _ in range(CODE_LENGTH))


def normalize_code(code: str) -> str:
    return "".join(code.split()).upper().replace("-", "")


def clean_nickname(value: str) -> str:
    nickname = " ".join(value.split())
    if not 1 <= len(nickname) <= NICKNAME_MAX:
        raise ValueError(f"nickname must be 1-{NICKNAME_MAX} characters")
    if any(not ch.isprintable() for ch in nickname):
        raise ValueError("nickname has control characters")
    return nickname


# ---- storage of users, requests and friendships ----


class CodeTaken(Exception):
    pass


class StoreUnavailable(Exception):
    """The database cannot be reached; the endpoints answer 503 (see FriendsRoute)."""


class FriendStore(Protocol):
    def create_user(self, nickname: str, token_hash: str, code: str) -> dict: ...
    def user_by_token(self, token_hash: str) -> dict | None: ...
    def user_by_code(self, code: str) -> dict | None: ...
    def rename(self, user_id: str, nickname: str) -> None: ...
    def set_code(self, user_id: str, code: str) -> None: ...
    def delete_user(self, user_id: str) -> None: ...
    def add_request(self, from_id: str, to_id: str) -> dict: ...
    def find_request(self, from_id: str, to_id: str) -> dict | None: ...
    def request(self, request_id: int) -> dict | None: ...
    def requests_of(self, user_id: str) -> tuple[list[dict], list[dict]]: ...
    def delete_request(self, request_id: int) -> None: ...
    def befriend(self, a: str, b: str) -> None: ...
    def are_friends(self, a: str, b: str) -> bool: ...
    def unfriend(self, a: str, b: str) -> bool: ...
    def friends_of(self, user_id: str) -> list[dict]: ...


def _pair(a: str, b: str) -> tuple[str, str]:
    return (a, b) if a < b else (b, a)


class MemoryFriendStore:
    """The same as PostgresFriendStore in memory; for the tests."""

    def __init__(self, clock: Clock = utc_now) -> None:
        self._clock = clock
        self._lock = threading.Lock()
        self._users: dict[str, dict] = {}
        self._requests: dict[int, dict] = {}
        self._friendships: set[tuple[str, str]] = set()
        self._next_request = 1

    def create_user(self, nickname, token_hash, code):
        with self._lock:
            if any(u["code"] == code for u in self._users.values()):
                raise CodeTaken
            user = {"id": str(uuid.uuid4()), "nickname": nickname, "token_hash": token_hash, "code": code,
                    "created_at": self._clock()}
            self._users[user["id"]] = user
            return dict(user)

    def user_by_token(self, token_hash):
        with self._lock:
            return next((dict(u) for u in self._users.values() if u["token_hash"] == token_hash), None)

    def user_by_code(self, code):
        with self._lock:
            return next((dict(u) for u in self._users.values() if u["code"] == code), None)

    def rename(self, user_id, nickname):
        with self._lock:
            self._users[user_id]["nickname"] = nickname

    def set_code(self, user_id, code):
        with self._lock:
            if any(u["code"] == code for u in self._users.values()):
                raise CodeTaken
            self._users[user_id]["code"] = code

    def delete_user(self, user_id):
        with self._lock:
            self._users.pop(user_id, None)
            self._requests = {k: r for k, r in self._requests.items() if user_id not in (r["from_id"], r["to_id"])}
            self._friendships = {p for p in self._friendships if user_id not in p}

    def add_request(self, from_id, to_id):
        with self._lock:
            request = {"id": self._next_request, "from_id": from_id, "to_id": to_id, "created_at": self._clock()}
            self._requests[request["id"]] = request
            self._next_request += 1
            return dict(request)

    def find_request(self, from_id, to_id):
        with self._lock:
            return next((dict(r) for r in self._requests.values()
                         if r["from_id"] == from_id and r["to_id"] == to_id), None)

    def request(self, request_id):
        with self._lock:
            found = self._requests.get(request_id)
            return dict(found) if found else None

    def requests_of(self, user_id):
        with self._lock:
            def row(r, other):
                return {"id": r["id"], "user_id": other, "nickname": self._users[other]["nickname"],
                        "created_at": r["created_at"]}
            ordered = sorted(self._requests.values(), key=lambda r: r["id"])
            incoming = [row(r, r["from_id"]) for r in ordered if r["to_id"] == user_id]
            outgoing = [row(r, r["to_id"]) for r in ordered if r["from_id"] == user_id]
            return incoming, outgoing

    def delete_request(self, request_id):
        with self._lock:
            self._requests.pop(request_id, None)

    def befriend(self, a, b):
        with self._lock:
            self._friendships.add(_pair(a, b))
            self._requests = {k: r for k, r in self._requests.items() if {r["from_id"], r["to_id"]} != {a, b}}

    def are_friends(self, a, b):
        with self._lock:
            return _pair(a, b) in self._friendships

    def unfriend(self, a, b):
        with self._lock:
            pair = _pair(a, b)
            present = pair in self._friendships
            self._friendships.discard(pair)
            return present

    def friends_of(self, user_id):
        with self._lock:
            ids = [b if a == user_id else a for a, b in self._friendships if user_id in (a, b)]
            return sorted(({"user_id": i, "nickname": self._users[i]["nickname"]} for i in ids),
                          key=lambda f: (f["nickname"], f["user_id"]))


SCHEMA = """
CREATE TABLE IF NOT EXISTS friend_users (
    id UUID PRIMARY KEY,
    nickname TEXT NOT NULL CHECK (char_length(nickname) BETWEEN 1 AND 20),
    token_sha256 TEXT NOT NULL UNIQUE,
    code TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS friend_requests (
    id BIGSERIAL PRIMARY KEY,
    from_user UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    to_user UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (from_user, to_user),
    CHECK (from_user <> to_user)
);
CREATE INDEX IF NOT EXISTS friend_requests_to_idx ON friend_requests (to_user);
CREATE TABLE IF NOT EXISTS friendships (
    user_a UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    user_b UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_a, user_b),
    CHECK (user_a < user_b)
);
CREATE INDEX IF NOT EXISTS friendships_b_idx ON friendships (user_b);
"""


class PostgresFriendStore:
    def __init__(self, database_url: str):
        import psycopg  # imported here so the in-memory store needs no driver

        self._psycopg = psycopg
        self.database_url = database_url
        with self._connect() as connection:
            connection.execute(SCHEMA)

    def _connect(self):
        try:
            return self._psycopg.connect(self.database_url, connect_timeout=5)
        except self._psycopg.OperationalError as error:
            raise StoreUnavailable from error

    def _one(self, sql, params=()):
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, params)
            return cursor.fetchone()

    def _run(self, sql, params=()):
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(sql, params)
            return cursor.rowcount

    @staticmethod
    def _user(row):
        if row is None:
            return None
        return {"id": str(row[0]), "nickname": row[1], "code": row[2], "created_at": row[3]}

    def create_user(self, nickname, token_hash, code):
        try:
            row = self._one(
                "INSERT INTO friend_users (id, nickname, token_sha256, code) VALUES (%s, %s, %s, %s) "
                "RETURNING id, nickname, code, created_at",
                (uuid.uuid4(), nickname, token_hash, code),
            )
        except self._psycopg.errors.UniqueViolation as error:
            raise CodeTaken from error
        return self._user(row)

    def user_by_token(self, token_hash):
        return self._user(self._one(
            "SELECT id, nickname, code, created_at FROM friend_users WHERE token_sha256 = %s", (token_hash,)))

    def user_by_code(self, code):
        return self._user(self._one(
            "SELECT id, nickname, code, created_at FROM friend_users WHERE code = %s", (code,)))

    def rename(self, user_id, nickname):
        self._run("UPDATE friend_users SET nickname = %s WHERE id = %s", (nickname, user_id))

    def set_code(self, user_id, code):
        try:
            self._run("UPDATE friend_users SET code = %s WHERE id = %s", (code, user_id))
        except self._psycopg.errors.UniqueViolation as error:
            raise CodeTaken from error

    def delete_user(self, user_id):
        # Requests and friendships go with it (ON DELETE CASCADE).
        self._run("DELETE FROM friend_users WHERE id = %s", (user_id,))

    @staticmethod
    def _request(row):
        if row is None:
            return None
        return {"id": row[0], "from_id": str(row[1]), "to_id": str(row[2]), "created_at": row[3]}

    def add_request(self, from_id, to_id):
        return self._request(self._one(
            "INSERT INTO friend_requests (from_user, to_user) VALUES (%s, %s) "
            "ON CONFLICT (from_user, to_user) DO UPDATE SET from_user = EXCLUDED.from_user "
            "RETURNING id, from_user, to_user, created_at",
            (from_id, to_id),
        ))

    def find_request(self, from_id, to_id):
        return self._request(self._one(
            "SELECT id, from_user, to_user, created_at FROM friend_requests WHERE from_user = %s AND to_user = %s",
            (from_id, to_id),
        ))

    def request(self, request_id):
        return self._request(self._one(
            "SELECT id, from_user, to_user, created_at FROM friend_requests WHERE id = %s", (request_id,)))

    def requests_of(self, user_id):
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """
                SELECT r.id, r.from_user, r.to_user, r.created_at, f.nickname, t.nickname
                FROM friend_requests r
                JOIN friend_users f ON f.id = r.from_user
                JOIN friend_users t ON t.id = r.to_user
                WHERE r.from_user = %s OR r.to_user = %s
                ORDER BY r.id
                """,
                (user_id, user_id),
            )
            incoming, outgoing = [], []
            for rid, from_id, to_id, created_at, from_name, to_name in cursor.fetchall():
                if str(to_id) == user_id:
                    incoming.append({"id": rid, "user_id": str(from_id), "nickname": from_name, "created_at": created_at})
                else:
                    outgoing.append({"id": rid, "user_id": str(to_id), "nickname": to_name, "created_at": created_at})
            return incoming, outgoing

    def delete_request(self, request_id):
        self._run("DELETE FROM friend_requests WHERE id = %s", (request_id,))

    def befriend(self, a, b):
        low, high = _pair(a, b)
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                "INSERT INTO friendships (user_a, user_b) VALUES (%s, %s) ON CONFLICT DO NOTHING", (low, high))
            cursor.execute(
                "DELETE FROM friend_requests WHERE (from_user = %s AND to_user = %s) OR (from_user = %s AND to_user = %s)",
                (a, b, b, a),
            )

    def are_friends(self, a, b):
        return self._one("SELECT 1 FROM friendships WHERE user_a = %s AND user_b = %s", _pair(a, b)) is not None

    def unfriend(self, a, b):
        return self._run("DELETE FROM friendships WHERE user_a = %s AND user_b = %s", _pair(a, b)) > 0

    def friends_of(self, user_id):
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                """
                SELECT u.id, u.nickname FROM friendships s
                JOIN friend_users u ON u.id = CASE WHEN s.user_a = %s THEN s.user_b ELSE s.user_a END
                WHERE s.user_a = %s OR s.user_b = %s
                ORDER BY u.nickname, u.id
                """,
                (user_id, user_id, user_id),
            )
            return [{"user_id": str(row[0]), "nickname": row[1]} for row in cursor.fetchall()]


# ---- positions (memory only) and rate limits ----


@dataclass(frozen=True)
class SharedLocation:
    lat: float
    lon: float
    accuracy_m: float
    updated_at: datetime
    share_minutes: int | None
    sharing_until: datetime

    @property
    def expires_at(self) -> datetime:
        return min(self.sharing_until, self.updated_at + FRESH_FOR)


class LocationBook:
    """The latest position of each sharing user, nothing older, nowhere else."""

    def __init__(self, clock: Clock = utc_now) -> None:
        self._clock = clock
        self._lock = threading.Lock()
        self._latest: dict[str, SharedLocation] = {}

    def _active(self, user_id: str, now: datetime) -> SharedLocation | None:
        entry = self._latest.get(user_id)
        if entry is not None and now >= entry.expires_at:
            del self._latest[user_id]
            return None
        return entry

    def put(self, user_id: str, lat: float, lon: float, accuracy_m: float,
            share_minutes: int | None = None) -> SharedLocation:
        """Starts sharing for ``share_minutes`` from now, or updates the running
        share (its end stays where it was; another duration starts over).
        Without ``share_minutes`` (the app's on/off switch) the share has no fixed
        end: every update moves it to now + FRESH_FOR, so it ends by itself
        10 minutes after the phone stops sending.
        Raises RateLimited when the running share was updated < 15 s ago."""
        now = self._clock()
        with self._lock:
            current = self._active(user_id, now)
            if current is not None and current.share_minutes == share_minutes:
                wait = current.updated_at + LOCATION_MIN_INTERVAL - now
                if wait > timedelta(0):
                    raise RateLimited(wait)
                until = current.sharing_until if share_minutes is not None else now + FRESH_FOR
            elif share_minutes is None:
                until = now + FRESH_FOR
            else:
                until = now + timedelta(minutes=share_minutes)
            entry = SharedLocation(lat, lon, accuracy_m, now, share_minutes, until)
            self._latest[user_id] = entry
            return entry

    def get(self, user_id: str) -> SharedLocation | None:
        with self._lock:
            return self._active(user_id, self._clock())

    def remove(self, user_id: str) -> None:
        with self._lock:
            self._latest.pop(user_id, None)

    def purge(self) -> None:
        now = self._clock()
        with self._lock:
            for user_id in [k for k, v in self._latest.items() if now >= v.expires_at]:
                del self._latest[user_id]


class RateLimited(Exception):
    def __init__(self, wait: timedelta):
        super().__init__("rate limited")
        self.wait = wait


class SlidingLimiter:
    def __init__(self, limit: int, window: timedelta, clock: Clock = utc_now) -> None:
        self.limit = limit
        self.window = window
        self._clock = clock
        self._lock = threading.Lock()
        self._hits: dict[str, deque[datetime]] = {}

    def hit(self, key: str) -> None:
        now = self._clock()
        with self._lock:
            hits = self._hits.setdefault(key, deque())
            while hits and now - hits[0] >= self.window:
                hits.popleft()
            if len(hits) >= self.limit:
                raise RateLimited(hits[0] + self.window - now)
            hits.append(now)
            # Drop idle keys now and then so the dict does not grow without end.
            if len(self._hits) > 10_000:
                self._hits = {k: v for k, v in self._hits.items() if v and now - v[-1] < self.window}


class Friends:
    """Everything the endpoints share: the store and the in-memory parts."""

    def __init__(self, store: FriendStore, clock: Clock = utc_now) -> None:
        self.store = store
        self.clock = clock
        self.locations = LocationBook(clock)
        self.actions = SlidingLimiter(ACTION_LIMIT, ACTION_WINDOW, clock)
        self.signups = SlidingLimiter(SIGNUP_LIMIT, SIGNUP_WINDOW, clock)


def open_friends(database_url: str | None) -> Friends | None:
    """The feature with its tables, or None (endpoints answer 503) without a database."""
    if not database_url:
        return None
    try:
        return Friends(PostgresFriendStore(database_url))
    except Exception:  # never let the optional feature stop the API
        logger.exception("friends: could not prepare the tables; friend endpoints are off")
        return None


# ---- endpoints ----


class FriendsRoute(APIRoute):
    """A database that is down answers 503 friends_unavailable (which the app
    already shows) with one log line, not a 500 and a traceback per poll."""

    def get_route_handler(self):
        handler = super().get_route_handler()

        async def guarded(request: Request) -> Response:
            try:
                return await handler(request)
            except StoreUnavailable:
                logger.warning("friends: database unavailable")
                return JSONResponse({"detail": "friends_unavailable"}, status_code=503)

        return guarded


router = APIRouter(prefix="/api/friends", tags=["friends"], route_class=FriendsRoute)


class NicknameBody(BaseModel):
    nickname: str

    @field_validator("nickname")
    @classmethod
    def _clean(cls, value: str) -> str:
        return clean_nickname(value)


class CodeBody(BaseModel):
    code: str = Field(max_length=32)


class LocationBody(BaseModel):
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    accuracy_m: float = Field(ge=0, le=100_000)
    # Omitted by the app's on/off switch (no fixed end); 30/60/180 from older builds.
    share_minutes: Literal[30, 60, 180] | None = None


def iso(value: datetime | None) -> str | None:
    return value.astimezone(timezone.utc).isoformat(timespec="seconds") if value else None


def friends_feature(request: Request) -> Friends:
    friends = getattr(request.app.state, "friends", None)
    if friends is None:
        raise HTTPException(status_code=503, detail="friends_unavailable")
    return friends


def current_user(request: Request, friends: Friends = Depends(friends_feature)) -> dict:
    header = request.headers.get("authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() != "bearer" or not token.strip():
        raise HTTPException(status_code=401, detail="missing_token", headers={"WWW-Authenticate": "Bearer"})
    user = friends.store.user_by_token(hash_token(token.strip()))
    if user is None:
        raise HTTPException(status_code=401, detail="invalid_token", headers={"WWW-Authenticate": "Bearer"})
    return user


def too_many(error: RateLimited) -> HTTPException:
    seconds = max(1, int(error.wait.total_seconds() + 0.999))
    return HTTPException(status_code=429, detail="rate_limited", headers={"Retry-After": str(seconds)})


def me_view(user: dict) -> dict:
    return {"user_id": user["id"], "nickname": user["nickname"], "code": user["code"]}


def with_fresh_code(attempt: Callable[[str], object]) -> str:
    for _ in range(20):
        code = new_code()
        try:
            attempt(code)
            return code
        except CodeTaken:
            continue
    raise HTTPException(status_code=503, detail="no_free_code")


@router.post("/me", status_code=201)
def create_me(body: NicknameBody, request: Request, friends: Friends = Depends(friends_feature)) -> dict:
    from app.access_log import client_ip  # the same address the log hashes; kept only in memory

    try:
        friends.signups.hit(hash_token(client_ip(request.scope)))
    except RateLimited as error:
        raise too_many(error) from error
    token = secrets.token_urlsafe(32)
    created: dict = {}

    def attempt(code: str) -> None:
        created.update(friends.store.create_user(body.nickname, hash_token(token), code))

    with_fresh_code(attempt)
    return {**me_view(created), "token": token}


@router.get("/me")
def get_me(user: dict = Depends(current_user)) -> dict:
    return me_view(user)


@router.patch("/me")
def rename_me(body: NicknameBody, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    friends.store.rename(user["id"], body.nickname)
    return {**me_view(user), "nickname": body.nickname}


@router.post("/me/code")
def renew_code(user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    try:
        friends.actions.hit(user["id"])
    except RateLimited as error:
        raise too_many(error) from error
    code = with_fresh_code(lambda c: friends.store.set_code(user["id"], c))
    return {**me_view(user), "code": code}


@router.delete("/me", status_code=204)
def delete_me(user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> Response:
    friends.locations.remove(user["id"])
    friends.store.delete_user(user["id"])
    return Response(status_code=204)


@router.post("/requests")
def send_request(body: CodeBody, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    try:
        friends.actions.hit(user["id"])
    except RateLimited as error:
        raise too_many(error) from error
    target = friends.store.user_by_code(normalize_code(body.code))
    if target is None:
        raise HTTPException(status_code=404, detail="unknown_code")
    if target["id"] == user["id"]:
        raise HTTPException(status_code=400, detail="own_code")
    friend = {"user_id": target["id"], "nickname": target["nickname"]}
    if friends.store.are_friends(user["id"], target["id"]):
        return {"status": "already_friends", "friend": friend}
    # They asked first: asking back is accepting.
    if friends.store.find_request(target["id"], user["id"]) is not None:
        friends.store.befriend(user["id"], target["id"])
        return {"status": "accepted", "friend": friend}
    existing = friends.store.find_request(user["id"], target["id"])
    request = existing or friends.store.add_request(user["id"], target["id"])
    return {"status": "pending", "request_id": request["id"], "friend": friend}


@router.get("/requests")
def list_requests(user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    incoming, outgoing = friends.store.requests_of(user["id"])

    def view(rows):
        return [{"id": r["id"], "user_id": r["user_id"], "nickname": r["nickname"], "created_at": iso(r["created_at"])}
                for r in rows]

    return {"incoming": view(incoming), "outgoing": view(outgoing)}


def own_request(friends: Friends, request_id: int, user_id: str, incoming_only: bool) -> dict:
    found = friends.store.request(request_id)
    if found is None or not (found["to_id"] == user_id or (not incoming_only and found["from_id"] == user_id)):
        raise HTTPException(status_code=404, detail="unknown_request")
    return found


@router.post("/requests/{request_id}/accept")
def accept_request(request_id: int, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    found = own_request(friends, request_id, user["id"], incoming_only=True)
    friends.store.befriend(found["from_id"], user["id"])
    return {"status": "accepted"}


@router.post("/requests/{request_id}/decline", status_code=204)
@router.delete("/requests/{request_id}", status_code=204)
def decline_request(request_id: int, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> Response:
    """Declines an incoming request or withdraws an outgoing one."""
    own_request(friends, request_id, user["id"], incoming_only=False)
    friends.store.delete_request(request_id)
    return Response(status_code=204)


@router.put("/location")
def put_location(body: LocationBody, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    try:
        entry = friends.locations.put(user["id"], body.lat, body.lon, body.accuracy_m, body.share_minutes)
    except RateLimited as error:
        raise too_many(error) from error
    return {"sharing_until": iso(entry.sharing_until), "expires_at": iso(entry.expires_at)}


@router.delete("/location", status_code=204)
def stop_location(user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> Response:
    friends.locations.remove(user["id"])
    return Response(status_code=204)


@router.get("")
def list_friends(user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> dict:
    friends.locations.purge()
    rows = []
    for friend in friends.store.friends_of(user["id"]):
        shared = friends.locations.get(friend["user_id"])
        rows.append({
            **friend,
            "location": None if shared is None else {
                "lat": shared.lat, "lon": shared.lon, "accuracy_m": shared.accuracy_m,
                "updated_at": iso(shared.updated_at),
            },
            "sharing_until": iso(shared.sharing_until) if shared else None,
        })
    mine = friends.locations.get(user["id"])
    return {"friends": rows, "me": {"sharing_until": iso(mine.sharing_until) if mine else None}}


@router.delete("/{user_id}", status_code=204)
def unfriend(user_id: str, user: dict = Depends(current_user), friends: Friends = Depends(friends_feature)) -> Response:
    try:
        other = str(uuid.UUID(user_id))
    except ValueError as error:
        raise HTTPException(status_code=404, detail="unknown_friend") from error
    friends.store.unfriend(user["id"], other)
    return Response(status_code=204)
