# 실버패스 (가제) 동기화 서버

Node.js 24의 HTTP, SQLite와 fetch로 계정, 차량 연결, 운전 조건, 주행 계획 및 모의 택시 할인권을 관리한다.

```bash
# 저장소 루트에서 실행
node server/src/server.js
# 또는 본인의 네이버 키가 든 .env를 읽어 실행
node --env-file=.env server/src/server.js
```

| 설정 | 기본값 또는 용도 |
| --- | --- |
| `BIND_HOST` | `127.0.0.1` |
| `PORT` | `8080` |
| `DB_PATH` | 프로젝트 루트 `.local/silverpass.db` |
| `NAVER_MAPS_CLIENT_ID`, `NAVER_MAPS_CLIENT_SECRET` | Geocoding 및 Directions 5 |
| `SEARCH_CLIENT_ID`, `SEARCH_CLIENT_SECRET` | 선택 항목인 NAVER API HUB 지역 검색 |
| `TRUST_PROXY` | 기본값 꺼짐. 직접 관리하는 프록시가 전달 헤더를 정리하는 환경에서만 `1`로 지정 |

Maps 키가 없으면 경로와 주소 검색은 이용할 수 없고, 계정·동기화·모의 할인권은 로컬에서 사용할 수 있다. 서버의 Maps 키 설정은 [개발 환경](../docs/SETUP.md)을 참고한다.

앱은 `Authorization: Bearer <토큰>`을 사용한다. 서버는 원본 토큰을 생성 시 한 번 반환하고, 데이터베이스에는 해시만 저장한다. 이름 기반 시연 계정에는 전화번호 인증이 없다.

코드 수정 후 `node --test server/test/*.test.js`로 확인한다. [데이터와 실행 범위](SECURITY.md)를 참고한다.

## API
| 메서드 | 경로 | 토큰 | 설명 |
|---|---|---|---|
| POST | `/v1/accounts` `{name}` | — | 계정 생성 → `{token, account}` (IP당 시간당 10개) |
| GET | `/v1/me` | 계정 | 계정·운전 조건·이번 달 할인권 요약 |
| PUT | `/v1/me/conditions` `{quietHours:{start,end}\|null, avoidHighway, version}` | 계정 | 운전 조건 수정. 분 단위(0~1439, 15분 단위). `version`이 다르면 409 `version_conflict` + `current` |
| DELETE | `/v1/me` | 계정 | 계정 삭제(연결·할인권 기록 함께 삭제) |
| GET | `/v1/me/coupons` | 계정 | 이번 달(한국 시각) 남은 횟수·사용 내역 |
| POST | `/v1/me/coupons/redeem` `{requestId: UUID}` | 계정 | 모의 할인권 1회 사용. 같은 requestId는 한 번만(재요청은 200 `alreadyDone`). 한도 초과 409 `limit_reached` |
| GET | `/v1/me/vehicles` | 계정 | 연결된 차량 |
| DELETE | `/v1/me/vehicles/{vehicleId}` | 계정 | 차량 연결 해제 |
| POST | `/v1/pairings/claim` `{code}` | 계정 | 차량 화면의 6자리 연결번호로 연결. 없음 404, 만료 410, 추측 제한 429 |
| POST | `/v1/plan/geocode` `{query}` | 계정 | 장소 이름·주소 → 좌표 후보(NAVER API HUB 검색-지역 + 네이버 Geocoding을 합쳐 최대 8개, 같은 좌표는 하나로). 계정 10분 30회 |
| POST | `/v1/plan/reverse-geocode` `{lat,lon}` | 계정 | 현재 위치 좌표 → 도로명 주소. 조회 결과 `{address}`, 해당 주소가 없으면 `null`. 계정 10분 30회, 전체 시간당 1000회 |
| POST | `/v1/plan/static-map` `{latCell,lonCell,zoom,width?}` | 계정 | 후보 경로 카드의 지도 배경 이미지. 지도 중심 위도·경도를 100배 한 정수, 줌, 너비(384~768, 3의 배수)를 받고 `{image}`(Base64 PNG)를 반환한다. 계정 10분 30회 |
| POST | `/v1/plan/routes` `{start:{lat,lon}, goal:{lat,lon}}` | 계정 | 네이버 Directions 5 옵션 3가지(추천·자동차 전용도로 피하기·무료도로 우선): 거리·시간·통행료·고속국도 이름·간소화한 경로 좌표와 고속도로 구간 인덱스(기본 최대 150점에 진입·진출 좌표 추가). 계정 10분 20회, 전체 시간당 300회 |
| GET / PUT / DELETE | `/v1/me/plan` | 계정 | 주행 계획(계정당 1개): 출발지·목적지·출발 시각(지금-1시간~14일)·옵션·요약. 연결된 차량의 `/v1/vehicle/accounts`에는 출발 시각을 제외한 `plan`이 포함된다 |
| POST | `/v1/vehicles` `{name}` | — | 차량 등록 → `{token, vehicle}` |
| POST | `/v1/vehicle/pairing-codes` | 차량 | 연결번호 발급(5분, 1회용, 새로 받으면 이전 번호 무효) |
| GET | `/v1/vehicle/accounts` | 차량 | 이 차량에 연결된 계정들의 조건·할인권 요약(운전자 선택용) |
| DELETE | `/v1/vehicle/accounts/{accountId}` | 차량 | 연결 해제 |
| DELETE | `/v1/vehicle` | 차량 | 차량 삭제 |
| GET | `/healthz` | — | 상태 |

오류는 `{"error": "<코드>", ...}`. 400 입력 오류(`field` 포함), 401 인증, 404, 405, 409, 410, 413, 415, 429, 503(`capacity_reached`).
