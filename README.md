# CBNU UTCI Map

충북대학교 캠퍼스의 그늘과 체감온도(UTCI)를 지도에 보여 주는 Android + FastAPI 프로젝트입니다.
지금은 선택한 날짜·시각의 **건물 그림자**를 API로 돌려줍니다. 지형·나무 그늘과 체감온도는 다음 단계에서 붙입니다.

## 시스템 구조

```text
Android (MapLibre)
        │ HTTPS REST / GeoJSON
        ▼
Cloudflare Tunnel (선택)
        │ http://api:8000
        ▼
FastAPI ─────────────── PostgreSQL + PostGIS (선택)
  │  Astral / Shapely / PyProj
  └─ 태양 위치 및 2D 건물 그림자
```

PostgreSQL은 Compose 네트워크에만 연결되며 호스트의 `5432` 포트를 공개하지 않습니다. API 개발 포트도 `127.0.0.1:8000`에만 바인딩합니다.

## 디렉터리

```text
backend/  FastAPI, 공간·태양·기상 계산 서비스, 테스트
android/  Kotlin 네이티브 Android 앱
data/     캠퍼스 경계·건물·지형·기상 스냅샷 (커밋된 고정 데이터)
scripts/  스냅샷을 다시 만드는 일회성 수집 스크립트
infra/    Docker Compose, PostGIS 초기화
```

`scripts/`는 앱이나 API가 실행 중에 호출하지 않습니다. `data/`의 스냅샷을 다시 만들 때만 사람이 직접 돌립니다.

## 빠른 실행

### Docker Compose

```bash
cp .env.example .env
docker compose --env-file .env -f infra/docker-compose.yml up --build
```

확인:

```bash
curl http://127.0.0.1:8000/health
curl 'http://127.0.0.1:8000/api/shadows?datetime=2026-09-09T14%3A00%3A00%2B09%3A00&lat=36.6268&lon=127.4583'
```

종료는 `docker compose --env-file .env -f infra/docker-compose.yml down`입니다. 데이터는 `postgres_data` 볼륨에 유지됩니다.

### 로컬 Backend

`DATABASE_URL`이 없으면 API는 커밋된 `data/cbnu_buildings.geojson`을 읽으므로 PostGIS 없이도 개발할 수 있습니다.

```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r backend/requirements-dev.txt
PYTHONPATH=backend uvicorn app.main:app --reload
PYTHONPATH=backend pytest backend/tests
```

## Android 실행

1. Android Studio에서 `android/`를 엽니다.
2. JDK 17, Android SDK 35를 선택하고 Gradle Sync를 실행합니다.
3. API 26 이상의 에뮬레이터나 기기에서 `app`을 실행합니다.

지금 앱은 충북대학교 지도를 띄우는 데까지 되어 있고, API는 아직 연결하지 않았습니다.

## API

### `GET /health`

```json
{"status":"ok"}
```

### `GET /api/buildings`

건물을 GeoJSON `FeatureCollection`으로 반환합니다.

### `GET /api/shadows`

다음 중 한 시간 형식을 사용합니다.

```text
/api/shadows?datetime=2026-09-09T14:00:00+09:00&lat=36.6268&lon=127.4583
/api/shadows?date=2026-09-09&time=14:00&lat=36.6268&lon=127.4583
```

timezone 없는 값은 `Asia/Seoul`로 해석하고, offset이 있는 값은 같은 순간의 서울 시각으로 바꿉니다. 결과에는 현지 ISO datetime, 태양 고도·방위각, 그림자 GeoJSON, 전체/높이 보유/누락 건물 수가 들어 있습니다. 태양 고도가 0° 이하면 `features`가 빈 컬렉션이고, meter 높이가 없는 건물은 그림자 계산에서 빠집니다.

## 좌표계와 그림자 계산

geometry는 지도 렌더링에 맞는 `EPSG:4326`으로 저장하고, meter 단위 연산은 Korea 2000 / Unified CS인 `EPSG:5179`로 투영해서 합니다. 응답 직전에 다시 `EPSG:4326`으로 바꿉니다.

계산 순서:

1. Astral로 서울 시각의 태양 고도와 북쪽 기준 시계방향 방위각을 구합니다.
2. `length = height / tan(altitude)`로 그림자 길이를 구합니다.
3. 태양 방위각의 반대 방향으로 east/north 이동 벡터를 만듭니다.
4. 원 건물, 이동된 건물, 각 경계 선분이 이동하며 만드는 사각형을 합집합합니다.

현재 한계:

- 지형, 지붕 모양, 나무와 시설물, 주변 건물에 의한 차폐를 고려하지 않습니다.
- 낮은 태양 고도에서는 그림자가 매우 길어지며 최대 길이 제한이 없습니다.
- meter 높이가 없는 건물에는 층수 환산이나 기본 높이를 쓰지 않으므로 그림자가 없습니다. 지금 105동 중 38동이 여기에 해당합니다.

## 데이터와 PostGIS

`data/`의 파일은 모두 커밋된 고정 스냅샷입니다. **앱과 API는 실행 중에 OSM·VWorld·data.go.kr을 호출하지 않습니다.**

| 파일 | 내용 |
|---|---|
| `cbnu_campus_boundary.geojson` | OSM 캠퍼스 경계 |
| `cbnu_buildings.geojson` | 경계 안 건물 105동 (높이 보유 67동) |
| `cbnu_building_ledger.json` | 건축물대장 표제부 |
| `cbnu_campus_parcels.json` | 대장 조회용 필지(PNU) |
| `cbnu_building_aliases.json` | 자동 매칭이 닿지 않는 건물의 수동 대응표 |
| `cbnu_buildings_match_report.json` | 수집·필터·높이 출처 통계 |
| `kma_asos_131_hourly.csv` | 기상청 청주 ASOS(131) 시간자료 11,808시간 (2025-06-01 ~ 2026-10-05) |
| `kma_asos_131_hourly.meta.json` | 위 자료의 출처·기간·열 설명 |
| `cbnu_dtm_5m.npz`, `cbnu_landcover.geojson`, `cbnu_tree_canopy.geojson`, `cbnu_street_trees.geojson`, `cbnu_walk_network.geojson` | 지형·토지피복·나무·보행로 (체감온도 단계에서 사용) |

높이는 **국토교통부 건축물대장 표제부**를 우선하고 OSM `height` 태그를 보조로 씁니다. **층수는 미터로 환산하지 않습니다.** 추정값이 실측값과 구분 없이 지도에 나가는 것을 피하기 위해서입니다.

PostGIS를 쓰면 API가 시작할 때 스냅샷을 idempotent upsert합니다.

OSM 데이터는 [Open Database License(ODbL)](https://www.openstreetmap.org/copyright)를 따릅니다.

## 환경 변수

| 이름 | 기본값/역할 |
|---|---|
| `POSTGRES_DB` | `campus_shade` |
| `POSTGRES_USER` | `campus_shade` |
| `POSTGRES_PASSWORD` | 개발 기본값은 `change-me`; 배포 전 변경 |
| `DATABASE_URL` | API의 내부 PostgreSQL DSN. 없으면 GeoJSON 스냅샷을 읽음 |
| `BUILDING_DATA_PATH` | DB 미사용 및 DB 동기화에 사용할 GeoJSON 경로 |
| `WEATHER_DATA_PATH` | ASOS 시간자료 CSV 경로 |
| `DATA_GO_KR_API_KEY` | `scripts/fetch_building_ledger.py`, `scripts/fetch_kma_asos.py`용 공공데이터포털 키; 커밋 금지 |
| `CLOUDFLARE_TUNNEL_TOKEN` | 선택적 Tunnel token; 커밋 금지 |

## Cloudflare Tunnel

Cloudflare에서 Tunnel과 public hostname을 만든 뒤 service를 `http://api:8000`으로 지정하고 토큰을 `.env`에 넣습니다. 그다음 profile을 켭니다.

```bash
docker compose --env-file .env -f infra/docker-compose.yml --profile tunnel up --build
```

토큰이 없는 기본 실행에서는 cloudflared가 시작되지 않습니다.
