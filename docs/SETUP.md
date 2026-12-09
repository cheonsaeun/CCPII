# 개발 환경

JDK 17, Node.js 24, Android Studio와 Android SDK Platform 35를 사용한다. 모바일 앱은 일반 Android 에뮬레이터에서, 차량용 앱은 Pleos Connect 에뮬레이터에서 실행한다. Android Studio가 SDK를 자동으로 찾지 못하면 프로젝트 루트의 `local.properties`에서 `sdk.dir`을 본인의 SDK 경로로 지정한다.

## API와 계정

| 기능 | 필요한 항목 | 설정 위치 |
| --- | --- | --- |
| 운전 조건, 차량 연결, 모의 할인권 | 로컬 Node 서버. 외부 API 키 없이 동작 | 해당 없음 |
| 주소 검색 및 후보 경로 비교 | NAVER Cloud Maps 애플리케이션에서 Geocoding과 Directions 5 활성화 | 루트 `.env`의 `NAVER_MAPS_CLIENT_ID`, `NAVER_MAPS_CLIENT_SECRET` |
| 현재 위치의 도로명 주소 | Android 주소 조회로 전체 주소를 찾지 못할 때 NAVER Cloud Maps의 Reverse Geocoding 사용 | 주소 검색과 같은 `NAVER_MAPS_CLIENT_ID`, `NAVER_MAPS_CLIENT_SECRET` |
| 상호·장소명 검색 | 선택 항목. NAVER API HUB에서 검색 API를 활성화한 애플리케이션 필요 | `.env`의 `SEARCH_CLIENT_ID`, `SEARCH_CLIENT_SECRET` |
| 모바일 후보 경로 카드 지도 | 선택 항목. Static Map 활성화 | 주소 검색과 같은 `NAVER_MAPS_CLIENT_ID`, `NAVER_MAPS_CLIENT_SECRET` |
| 차량 기어 상태와 내비게이션 | Pleos Connect 에뮬레이터, Vehicle State SDK, NaviHelper SDK | 앱에 추가할 런타임 키 없음 |

NAVER Cloud Maps 콘솔에서 본인이 발급한 앱의 사용 항목을 확인한다. 주소와 경로를 테스트하려면 Geocoding과 Directions 5가 모두 필요하다. 지역 검색 키가 없으면 주소로 검색한다. Static Map을 설정하지 않으면 앱이 경로를 단순 도식으로 보여 준다. `.env.example`에는 필요한 이름만 들어 있다.

Pleos 개발을 이어갈 때는 본인 계정의 Pleos Playground에서 프로젝트를 만들고, 차량 앱 패키지 `com.silverpass.vehicle`과 본인 서명 인증서의 SHA-256을 등록한다. 공식 문서에서 Vehicle State와 NaviHelper는 **Ready to Use**로 안내한다. 현재 코드에는 Pleos Client ID, Client Secret, SDK Key를 읽는 부분이 없다. 새로 서버 기반 음성 기능을 추가하거나 앱 마켓에 등록할 때는 해당 SDK와 배포 절차에 맞춰 별도 키와 등록 요건을 확인한다.

공식 자료

- [NAVER Maps Directions 5](https://api.ncloud-docs.com/docs/ai-naver-mapsdirections-driving) · [Static Map](https://api.ncloud-docs.com/docs/application-maps-static) · [네이버지도 앱 연동](https://guide.ncloud-docs.com/docs/ko/application-maps-url-scheme-vpc) · [NAVER API HUB 지역 검색](https://api.ncloud-docs.com/docs/naver-api-hub-search-local)
- [Pleos 프로젝트 생성과 SDK 접근](https://document.pleos.ai/en/docs/pleos-only/create-my-project) · [Pleos 에뮬레이터 설치](https://document.pleos.ai/docs/connect/guide/getting-started/application-development/setup-connect-sdk-emulator)

## 실행

키가 필요하면 설정 파일을 먼저 복사하고 실제 값을 편집한다.

```bash
cp -n .env.example .env
node --env-file=.env server/src/server.js
```

키 없이 실행할 때는 `node server/src/server.js`를 사용한다. 서버는 기본적으로 Mac의 `127.0.0.1:8080`에 바인딩하며, 데이터베이스는 `.local/silverpass.db`에 만든다. 별도 터미널에서 `curl -fsS http://127.0.0.1:8080/healthz`로 상태를 확인할 수 있다.

```bash
source tools/env.sh
./gradlew :core:testDebugUnitTest :mobile:assembleDebug :vehicle:assembleDebug
adb devices
adb -s "$PHONE_SERIAL" reverse tcp:8080 tcp:8080
adb -s "$PHONE_SERIAL" install -r mobile/build/outputs/apk/debug/mobile-debug.apk
adb -s "$PLEOS_SERIAL" reverse tcp:8080 tcp:8080
adb -s "$PLEOS_SERIAL" install -r vehicle/build/outputs/apk/debug/vehicle-debug.apk
```

위 명령은 두 에뮬레이터가 떠 있어야 한다. Android Studio에서 시작하거나 `tools/start-phone.sh --window`와 `tools/start-emulator.sh --window`를 각각 사용할 수 있다. 기기 ID가 기본값과 다르면 `PHONE_SERIAL`과 `PLEOS_SERIAL`을 지정한다. 같은 패키지의 다른 빌드가 이미 설치된 경우 본인 테스트 계정이 없는 새 AVD에서 시작하면 이전 앱 데이터와 분리할 수 있다. 차량 화면 설정은 [에뮬레이터 안내](EMULATOR_NOTES.md)를 참고한다.

디버그 앱의 기본 서버 주소는 `http://127.0.0.1:8080`이다. 두 앱의 평문 통신은 디버그에서 루프백에만 허용한다. 본인 HTTPS 서버를 사용할 때는 빌드 시 `-Psilverpass.syncUrl=https://<본인-서버>`를 지정한다. 서버 주소가 없는 릴리스 빌드는 동기화 연결 실패 상태를 표시한다.

## 검증

```bash
node --test server/test/*.test.js
./gradlew :core:testDebugUnitTest
```

두 디버그 앱 설치와 포트 연결을 마쳤다면 `python3 tools/e2e/run.py --out /tmp/ccpii-e2e`로 연동을 확인할 수 있다. 경로 조회를 포함하려면 본인 네이버 설정이 필요하다. 시나리오는 연결한 서버에 테스트 계정과 차량 정보를 생성하므로 개인 개발용 SQLite 파일을 사용한다.
