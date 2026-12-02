# CBNU UTCI Map

충북대학교 캠퍼스의 그늘과 체감온도(UTCI)를 지도에 보여 주는 Android + FastAPI 프로젝트입니다.
선택한 날짜·시각에 대해 캠퍼스 4m 격자의 **추정 체감온도(UTCI)**, **건물 그림자**, 덜 더운 **도보 경로**를 API로 돌려줍니다. 체감온도는 지형·건물·나무가 만드는 그늘, 토지피복, 기상청 청주 ASOS 관측으로 계산합니다.

| 기능 | 상태 |
|---|---|
| 캠퍼스 건물 105동 (높이 보유 67동), `/api/buildings` | ✅ |
| 건물 평면 그림자 `/api/shadows` | ✅ |
| 체감온도 v1: 지형·건물·나무 그늘 + 토지피복 `/api/microclimate` | ✅ |
| 기상 스냅샷 2025-06-01 ~ 2026-10-05, API허브 키가 있으면 실시간 갱신 | ✅ |
| 기상 자료 기간 `/api/weather/period` | ✅ |
| 최단·균형·그늘 도보 경로 `/api/route` | ✅ |
| 환경 센서 위치 `/api/sensors` | ✅ |
| 위성 배경 지도 타일 `/api/tiles/satellite/…` | ✅ |
| 항공사진 나무 수관을 체감온도에 반영 | ✅ |
| 앱에서 히트맵·그림자·경로·위성 지도 보기 | ⏳ 앱 쪽 작업 |
| 가로수 입력 | 📝 파일만 있고 비어 있음 |

> 모든 값은 추정치입니다. 그림자는 단순화된 2D 근사이고, 체감온도는 캠퍼스 전체에 같은 기상값을 쓰며 그늘·지면 효과만 지점별로 반영합니다. 의사결정이나 안전 용도로 쓰면 안 됩니다.

## 시스템 구조

```text
Android (MapLibre)
        │ HTTPS REST / GeoJSON
        ▼
Cloudflare Tunnel (선택)
        │ http://api:8000
        ▼
FastAPI ─────────────── PostgreSQL + PostGIS (선택)
  │  Astral / Shapely / PyProj / pythermalcomfort
  ├─ 태양 위치 및 2D 건물 그림자
  ├─ 2m 지표 모델 광선 추적 → 4m 격자 체감온도(UTCI)
  ├─ 보행로 그래프 위 체감온도 가중 경로
  ├─ VWorld 항공사진 타일 중계 (키가 있을 때만, 받은 타일은 저장)
  └─ 기상청 API허브 (키가 있을 때만, 5분마다 새 관측)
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

로컬 실행은 `.env`를 자동으로 읽지 않습니다. 키가 없으면 커밋된 기상 스냅샷만으로 동작합니다. 실시간 기상이 필요하면 키만 넘깁니다. `.env`를 통째로 `source`하면 Compose용 `DATABASE_URL`까지 들어가 DB 연결이 깨질 수 있습니다.

```bash
KMA_APIHUB_KEY=$(grep '^KMA_APIHUB_KEY=' .env | cut -d= -f2-) PYTHONPATH=backend uvicorn app.main:app --reload
```

`/api/weather/period`의 `realtime`이 `true`면 실시간 기상이 켜진 것입니다. 서버 시작에는 지표 모델을 만드느라 약 5초가 걸립니다.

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

### `GET /api/sensors`

캠퍼스 환경 센서 9대의 설치 위치를 GeoJSON Point로 반환합니다. 속성은 `sensor`, `team`, 기록 기간(`start`, `end`), 판독 수(`readings`), 유효율(`temp_ok_pct`, `co2_ok_pct`)이고 측정값은 담지 않습니다. 원본(`data/raw/sensors/`)은 커밋하지 않고, 위치만 뽑은 `data/cbnu_sensors.geojson`을 `scripts/build_sensor_sites.py`로 만듭니다. 파일이 없으면 빈 컬렉션을 돌려줍니다.

### `GET /api/route`

선택 시각의 체감온도로 **최단(`shortest`)·균형(`balanced`)·그늘(`coolest`) 경로**를 찾습니다. 시간 형식은 `/api/shadows`와 같습니다.

```text
/api/route?from_lat=36.630931&from_lon=127.454222&to_lat=36.626035&to_lon=127.456245&datetime=2026-08-07T15:00:00+09:00
```

보행로는 OpenStreetMap의 걸을 수 있는 길 중 가장 큰 연결망(`data/cbnu_walk_network.geojson`, `scripts/build_walk_network.py`)입니다. 길을 4m 이하 조각으로 나눠 조각마다 체감온도 격자 값을 읽습니다.

- 조각 비용은 `길이 × (1 + α × 더위)`입니다. 더위는 그 시각 그늘의 체감온도(캠퍼스 하위 5%, 단 26°C 이상)보다 얼마나 더운지이고, α를 키워 가며 경로를 찾습니다.
- 그늘 경로는 최단 경로보다 최대 30%, 균형 경로는 15%까지 길어질 수 있습니다. 이미 나온 경로와 같으면 빠집니다.
- 밤이나, 어느 구간도 그늘보다 덥지 않은 시각에는 최단 경로만 돌려줍니다.
- 출발·도착점이 보행로에서 150m보다 멀면 422, 기상 자료가 없는 시각이면 404입니다.

각 경로(GeoJSON LineString)에는 거리(`length_m`), 최단 대비 추가 거리(`extra_m`), 걷는 시간(`walk_minutes`, 1.2 m/s 기준), 평균 체감온도(`mean_utci`), 강한 더위(UTCI 32°C 이상) 속을 걷는 시간(`strong_heat_minutes`), 햇빛 비율과 시간(`sun_share`, `sun_minutes`)이 들어 있습니다.

### `GET /api/tiles/satellite/{z}/{x}/{y}.jpeg`

앱의 위성 배경 지도용 VWorld 항공사진 타일입니다. 앱이 VWorld를 직접 부르지 않고 서버를 거치므로 VWorld 키는 서버에만 있습니다.

- 캠퍼스 주변(경도 127.43–127.49, 위도 36.61–36.645), 줌 10–19 타일만 내주고 나머지는 404입니다.
- 받은 타일은 `data/raw/vworld_satellite/`(커밋하지 않음)에 저장해 다시 씁니다. `VWORLD_API_KEY`가 없으면 저장된 타일만 내줍니다.

### `GET /api/weather/period`

기상 자료가 있는 기간과 실시간 여부를 반환합니다. 앱은 이 값으로 처음 열 날짜와 날짜 선택 범위를 정합니다.

```json
{"start":"2025-06-01T00:00:00+09:00","end":"2026-10-05T23:00:00+09:00","latest_observation":"2026-10-05T23:00:00+09:00","latest_full_date":"2026-10-05","realtime":false,"station":"청주 ASOS (131)"}
```

`latest_full_date`는 24시간 관측이 모두 있는 마지막 날입니다.

## 체감온도 계산 (v1)

### `GET /api/microclimate`

캠퍼스를 4m 격자로 나눠 선택 시각의 **추정 체감온도(UTCI)** 를 계산합니다. 시간 형식은 `/api/shadows`와 같고 좌표는 받지 않습니다.

```text
/api/microclimate?datetime=2025-08-05T15:00:00+09:00
```

응답에는 사용한 기상값(`weather`), 반영한 입력(`inputs`), 직달·산란 일사(`irradiance`), 격자 정보(`grid`), 요약(`summary`)과 격자별 `utci`, `mrt`(평균복사온도), `sunlit`(양지 비율) 배열이 들어 있습니다. 배열은 북서쪽 모서리부터 행 우선 순서이고, 캠퍼스 밖 셀은 `null`입니다. gzip 압축 시 약 80KB이고, 요청 하나에 약 0.5초가 걸립니다.

계산은 네 단계입니다.

1. 서버가 시작할 때 **지표 모델**을 2m 격자로 만듭니다. 지형(5m DTM) 위에 건물을 세우고 나무 수관(토지피복 숲 + 항공사진 수관 + 가로수)을 얹습니다. 같은 모델로 하늘이 열린 정도(SVF)를 36방위·200m 범위에서 한 번 계산해 둡니다.
2. 청주 ASOS의 시간 일사량을 Erbs 모델로 직달과 산란으로 나눕니다.
3. 요청마다 열린 땅의 2m 픽셀에서 태양 쪽으로 사람 가슴 높이(1.1m) 광선을 쏩니다. 지형이나 건물에 막히면 그늘, 수관을 지나면 그 수관의 투과율만큼만 통과합니다. 셀마다 이 값을 평균해 양지 비율로 쓰고, 토지피복에 따른 지면 반사율·가열 계수와 함께 평균복사온도를 계산합니다.
4. 기온·습도·바람과 함께 `pythermalcomfort`로 UTCI를 구합니다.

표면 물리값은 `backend/app/services/surfaces.py`에 모았습니다. 잔디의 지면 가열 계수만 관측으로 맞췄고 나머지는 문헌의 대략값인 **가정**입니다.

| 표면 | 반사율 | 지면 가열 (K per W/m²) |
|---|---|---|
| 포장 | 0.12 | 0.020 |
| 잔디·밭 | 0.20 | 0.012 (ASOS로 맞춤) |
| 나지·운동장 | 0.20 | 0.015 |
| 물 | 0.08 | 0.005 |
| 숲 바닥 | 0.15 | 0.012 |

| 수관 | 높이 | 투과율 (잎 있음 / 없음) |
|---|---|---|
| 활엽수림 | 12m | 0.20 / 0.60 |
| 혼효림 | 12m | 0.20 / 0.40 |
| 침엽수림 | 12m | 0.20 / 0.20 |
| 가로수 (기본) | 8m | 0.25 / 0.65 (침엽 0.25) |
| 항공사진 수관 | 수관 면적 40m² 미만 7m, 300m² 미만 10m, 그 이상 13m | 활엽수로 취급 |

한계:

- 기온·습도·바람은 캠퍼스 전체에 같은 기상청 값을 씁니다. 지점별 차이는 복사(그늘·지면) 효과만 반영됩니다.
- 토지피복지도는 캠퍼스 안 작은 숲·가로수·중정의 나무를 대부분 놓치므로, VWorld 항공사진에서 자동 추출한 수관(`data/cbnu_tree_canopy.geojson`, 473개, 약 35 ha)을 더합니다. 사진으로는 침엽수를 가려내기 어려워 모두 활엽수로 두고, 건물 그늘 속 짙은 잔디가 수관으로 잡히기도 합니다. 빠진 나무는 `data/cbnu_street_trees.geojson`에 직접 입력하면 서버를 다시 시작할 때 반영됩니다.
- 높이가 없는 건물(38동)은 그늘을 만들지 않습니다.
- 기상 자료가 없는 시각은 404를 반환합니다. 스냅샷 시작(2025-06-01) 이전과, 최근 관측으로부터 3시간이 지난 시각이 여기에 해당합니다.

### 실시간 기상

`KMA_APIHUB_KEY`(기상청 API허브, 지상관측 ASOS 시간자료 활용신청 필요)가 있으면 서버가 스냅샷 이후 빠진 시간을 API허브에서 채우고, 이후 5분마다 새 관측을 받아 메모리에 더합니다. 키가 없으면 커밋된 스냅샷만으로 동작하며 테스트도 이 모드로 돕니다.

- 한 시간의 관측은 처음에 일부 값이 빠진 채 올라왔다가 몇 분 뒤 채워지기도 합니다. 그래서 매번 최근 몇 시간을 다시 받아 덮어씁니다.
- 최근 관측 이후 3시간까지는 **최근 관측을 이어서** 씁니다. 응답의 `weather.observed_at`과 `weather.persisted`가 어느 관측을 썼는지 알려 줍니다.
- 한 시간의 값이 결측이면 직전 3시간 안의 마지막 값을 씁니다.
- API허브 호출은 `certifi` 인증서 묶음으로 검증합니다.

지면 온도는 `기온 + 0.012 × 지면 일사량`으로 근사합니다. 계수는 청주 ASOS의 지면온도·기온·일사량으로 맞췄습니다.

## 좌표계와 그림자 계산

geometry는 지도 렌더링에 맞는 `EPSG:4326`으로 저장하고, meter 단위 연산은 Korea 2000 / Unified CS인 `EPSG:5179`로 투영해서 합니다. 응답 직전에 다시 `EPSG:4326`으로 바꿉니다.

계산 순서:

1. Astral로 서울 시각의 태양 고도와 북쪽 기준 시계방향 방위각을 구합니다.
2. `length = height / tan(altitude)`로 그림자 길이를 구합니다.
3. 태양 방위각의 반대 방향으로 east/north 이동 벡터를 만듭니다.
4. 원 건물, 이동된 건물, 각 경계 선분이 이동하며 만드는 사각형을 합집합합니다.

현재 한계 (`/api/shadows`에 해당하며, 체감온도는 위의 광선 추적을 씁니다):

- 지형, 지붕 모양, 나무와 시설물, 주변 건물에 의한 차폐를 고려하지 않습니다.
- 낮은 태양 고도에서는 그림자가 매우 길어지며 최대 길이 제한이 없습니다.
- meter 높이가 없는 건물에는 층수 환산이나 기본 높이를 쓰지 않으므로 그림자가 없습니다. 지금 105동 중 38동이 여기에 해당합니다.

## 데이터와 PostGIS

`data/`의 파일은 모두 커밋된 고정 스냅샷입니다. **앱과 API는 실행 중에 OSM·data.go.kr을 호출하지 않습니다.** 실행 중 외부 호출은 키가 있을 때의 기상청 API허브(`KMA_APIHUB_KEY`)와, 저장되지 않은 위성 타일을 받을 때의 VWorld(`VWORLD_API_KEY`)뿐입니다.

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
| `cbnu_dtm_5m.npz` | 캠퍼스 주변 지형 5m 격자. 수치지도 1:5,000 등고선·표고점을 보간 (`scripts/build_terrain.py`) |
| `cbnu_landcover.geojson` | 환경부 토지피복지도를 캠퍼스 주변으로 잘라 표면 유형으로 묶은 것 (`scripts/build_landcover.py`) |
| `cbnu_street_trees.geojson` | 가로수. 직접 입력하는 파일로 지금은 비어 있음 |
| `cbnu_tree_canopy.geojson` | VWorld 항공사진에서 자동 추출한 나무 수관, 캠퍼스 경계 + 30m (`scripts/build_tree_canopy.py`) |
| `cbnu_walk_network.geojson` | 길찾기용 보행로, OSM에서 걸을 수 있는 길 중 가장 큰 연결망 (`scripts/build_walk_network.py`) |
| `cbnu_sensors.geojson` | 환경 센서 위치 (`scripts/build_sensor_sites.py`, 원본은 커밋하지 않음) |

높이는 **국토교통부 건축물대장 표제부**를 우선하고 OSM `height` 태그를 보조로 씁니다. **층수는 미터로 환산하지 않습니다.** 추정값이 실측값과 구분 없이 지도에 나가는 것을 피하기 위해서입니다.

PostGIS를 쓰면 API가 시작할 때 스냅샷을 idempotent upsert합니다.

OSM 데이터(캠퍼스 경계, 보행로)는 [Open Database License(ODbL)](https://www.openstreetmap.org/copyright)를 따릅니다. 항공사진은 VWorld 오픈API 이용약관을 따르며, 저장소에는 사진에서 추출한 수관 윤곽만 있고 타일은 커밋하지 않습니다.

## 환경 변수

| 이름 | 기본값/역할 |
|---|---|
| `POSTGRES_DB` | `campus_shade` |
| `POSTGRES_USER` | `campus_shade` |
| `POSTGRES_PASSWORD` | 개발 기본값은 `change-me`; 배포 전 변경 |
| `DATABASE_URL` | API의 내부 PostgreSQL DSN. 없으면 GeoJSON 스냅샷을 읽음 |
| `BUILDING_DATA_PATH` | DB 미사용 및 DB 동기화에 사용할 GeoJSON 경로 |
| `CAMPUS_BOUNDARY_PATH` | 체감온도 격자 범위로 쓰는 캠퍼스 경계 GeoJSON |
| `WEATHER_DATA_PATH` | ASOS 시간자료 CSV 경로 |
| `TERRAIN_DATA_PATH` | 지형 격자 (`cbnu_dtm_5m.npz`) |
| `LANDCOVER_DATA_PATH` | 토지피복 (`cbnu_landcover.geojson`) |
| `STREET_TREES_DATA_PATH` | 가로수 (`cbnu_street_trees.geojson`) |
| `TREE_CANOPY_DATA_PATH` | 항공사진 수관 (`cbnu_tree_canopy.geojson`) |
| `WALK_NETWORK_DATA_PATH` | 보행로 (`cbnu_walk_network.geojson`); 없으면 `/api/route`가 503 |
| `SENSORS_DATA_PATH` | 센서 위치 (`cbnu_sensors.geojson`); 없으면 빈 목록 |
| `SATELLITE_CACHE_DIR` | 위성 타일 저장 위치, 기본 `data/raw/vworld_satellite` |
| `KMA_APIHUB_KEY` | 기상청 API허브 인증키. 있으면 실시간 기상을 이어 받음; 커밋 금지 |
| `WEATHER_REFRESH_SECONDS` | API허브 조회 간격(초), 기본 300 |
| `VWORLD_API_KEY` | VWorld 키. 위성 타일 중계(서버)와 수관 추출·필지 수집 스크립트에 사용; 커밋 금지 |
| `VWORLD_DOMAIN` | VWorld 키 등록 도메인, 기본 `http://localhost` |
| `DATA_GO_KR_API_KEY` | `scripts/fetch_building_ledger.py`, `scripts/fetch_kma_asos.py`용 공공데이터포털 키; 커밋 금지 |
| `CLOUDFLARE_TUNNEL_TOKEN` | 선택적 Tunnel token; 커밋 금지 |

## Cloudflare Tunnel

Cloudflare에서 Tunnel과 public hostname을 만든 뒤 service를 `http://api:8000`으로 지정하고 토큰을 `.env`에 넣습니다. 그다음 profile을 켭니다.

```bash
docker compose --env-file .env -f infra/docker-compose.yml --profile tunnel up --build
```

토큰이 없는 기본 실행에서는 cloudflared가 시작되지 않습니다.
