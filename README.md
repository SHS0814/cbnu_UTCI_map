# CBNU UTCI Map

충북대학교 캠퍼스의 선택한 날짜·시각에 대해 **추정 체감온도(UTCI) 히트맵**, **건물 그림자**, **칸별 바람**과 **더위·추위를 피하는 보행 경로**를 지도에 보여 주는 Android + FastAPI 프로젝트입니다. 체감온도는 지형·건물·나무가 만드는 그늘, 토지피복, 건물을 돌아가는 바람, 기상청 청주 ASOS 관측으로 계산합니다.

## 빠른 실행

### Docker Compose

루트에서 환경 파일을 만든 뒤 실행합니다. `.env`는 커밋하지 않습니다.

```bash
cp .env.example .env
docker compose --env-file .env -f infra/docker-compose.yml up --build
```

확인:

```bash
curl http://127.0.0.1:8000/health
curl 'http://127.0.0.1:8000/api/shadows?datetime=2026-09-09T14%3A00%3A00%2B09%3A00&lat=36.6268&lon=127.4583'
```

종료는 `docker compose --env-file .env -f infra/docker-compose.yml down`입니다. 데이터는 `postgres_data` 볼륨에, VWorld 타일 캐시는 `satellite_cache` 볼륨에 유지됩니다.

Compose 프로젝트 이름의 기본값은 compose 파일이 있는 폴더 이름(`infra`)입니다. 같은 기계에서 두 번째 스택(다른 체크아웃이나 worktree)을 띄우면 컨테이너와 볼륨이 섞이므로 `-p`로 이름을 나누고 `API_PORT`로 호스트 포트를 바꿉니다.

```bash
API_PORT=8001 docker compose -p campus-shade-dev --env-file .env -f infra/docker-compose.yml up --build
```

서버는 시작할 때 바람 지도 32장과 2D 흐름을 미리 계산하므로 `/health`가 응답하기까지 약 20초 걸립니다.

### 로컬 Backend

`DATABASE_URL`이 없으면 API는 커밋된 `data/cbnu_buildings.geojson` 스냅샷을 읽으므로 PostGIS 없이도 개발할 수 있습니다. Python 3.13 기준입니다(`backend/Dockerfile`, CI와 같음).

```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r backend/requirements-dev.txt
PYTHONPATH=backend uvicorn app.main:app --reload
PYTHONPATH=backend pytest backend/tests
```

`--reload`로 자주 다시 시작할 때는 `WIND_FIELD_PRECOMPUTE=0`을 주면 바람 지도를 첫 요청 때 만들어 시작이 빨라집니다(값은 같습니다).

로컬 실행은 `.env`를 자동으로 읽지 않습니다. 키가 없으면 커밋된 기상 스냅샷의 마지막 날로 동작합니다. 실시간 기상이 필요하면 키만 넘깁니다. `.env`를 통째로 `source`하면 Compose용 `DATABASE_URL`(`db` 호스트)까지 들어가 DB 연결이 깨질 수 있습니다.

```bash
KMA_APIHUB_KEY=$(grep '^KMA_APIHUB_KEY=' .env | cut -d= -f2-) PYTHONPATH=backend uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

`/api/weather/period`의 `realtime`이 `true`면 실시간 기상이 켜진 것입니다.

## Android 실행

1. Android Studio에서 `android/`를 엽니다.
2. JDK 17, Android SDK 35를 선택하고 Gradle Sync를 실행합니다.
3. Backend를 띄운 뒤 API 26 이상의 에뮬레이터/기기에서 `app`을 실행합니다.

CLI 빌드와 단위 테스트는 `cd android && ./gradlew assembleDebug testDebugUnitTest`입니다. Android Studio 밖에서 처음 빌드하면 `android/local.properties`에 `sdk.dir=<Android SDK 경로>`가 필요할 수 있습니다(커밋하지 않음).

기본 API 주소는 Android 에뮬레이터에서 호스트를 가리키는 `http://10.0.2.2:8000/`입니다. URL은 `/`로 끝나야 합니다.

앱 주소는 Gradle 속성 `API_BASE_URL`로 바꿉니다(`.env`가 아닙니다). **Android Studio의 Run 버튼은 `-P` 옵션을 붙일 수 없어 기본값인 `10.0.2.2`로 되돌아갑니다.** 홈 디렉터리의 `~/.gradle/gradle.properties`에 넣어두면 Run 버튼에도 적용되고, 커밋되지 않아 팀원 설정과 충돌하지 않습니다.

```bash
echo 'API_BASE_URL=http://localhost:8000/' >> ~/.gradle/gradle.properties   # adb reverse로 실기기 테스트
echo 'API_BASE_URL=https://<배포 주소>/' >> ~/.gradle/gradle.properties        # Cloudflare Tunnel로 띄운 서버
```

CLI로 한 번만 지정할 수도 있습니다.

```bash
cd android
./gradlew installDebug -PAPI_BASE_URL=https://<배포 주소>/
```

로컬 HTTP 예외는 `10.0.2.2`와 `localhost`에만 허용됩니다. debug 빌드에는 `app/src/debug/`의 완화된 정책이 적용되어 임의 호스트로 평문 요청이 가능하고, release 빌드는 엄격한 정책을 유지합니다. 운영에서는 HTTPS 주소를 사용하십시오.

### 실기기로 테스트할 때

`10.0.2.2`는 에뮬레이터 전용 주소라 실기기에서는 닿지 않습니다. `adb reverse`로 폰의 `localhost`를 개발 PC에 연결하는 방식이 가장 안정적입니다. 공유기나 IP가 바뀌어도 영향을 받지 않고, `localhost`는 이미 cleartext 예외에 들어 있습니다. 앱 주소는 위처럼 `http://localhost:8000/`로 둡니다.

```bash
PYTHONPATH=backend uvicorn app.main:app --port 8000

# 폰의 localhost:8000 -> PC의 8000
adb reverse tcp:8000 tcp:8000
```

같은 Wi-Fi에서 PC의 LAN 주소로 직접 붙으려면 `--host 0.0.0.0`으로 띄우고 debug 빌드를 씁니다(기본값 `127.0.0.1`로는 폰이 못 붙습니다).

터널은 폰을 다시 연결할 때마다 사라지므로 그때마다 `adb reverse`를 다시 실행해야 합니다.

`adb`는 macOS 기본 설치 기준 `~/Library/Android/sdk/platform-tools/adb`에 있으며 PATH에 없을 수 있습니다.

무선 디버깅(Android 11+, 같은 Wi-Fi)에서도 `adb reverse`가 그대로 동작합니다. 폰의 개발자 옵션 → 무선 디버깅 → "페어링 코드로 기기 페어링"에서 주소와 코드를 확인합니다. 페어링 포트와 연결 포트는 서로 다릅니다.

```bash
adb pair <IP>:<페어링 포트>      # 최초 1회, 6자리 코드 입력
adb connect <IP>:<연결 포트>     # 무선 디버깅 메인 화면의 포트
adb reverse tcp:8000 tcp:8000
```
