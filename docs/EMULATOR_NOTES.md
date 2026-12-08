# Pleos Connect 에뮬레이터

1. Android Studio의 SDK Update Sites에 공식 문서의 OS별 Pleos 시스템 이미지 URL을 등록한다.
2. Android API 34의 Pleos Connect 이미지를 설치하고 Automotive AVD를 만든다. 일반 모바일용 AVD는 별도로 만든다.
3. Pleos 디버그 APK를 설치하고 로컬 서버용 `adb reverse`를 설정한다. [개발 환경](SETUP.md)의 기기별 설치 명령을 따른다.
4. 기본 Virtual Console 주소인 `http://127.0.0.1:8088/`을 열어 차량 기어를 변경하며 화면을 확인한다.

```bash
source tools/env.sh
tools/vconsole.sh gear Park
tools/vconsole.sh gear Drive
tools/vconsole.sh gear Park
```

- P에서는 운전자 선택과 출발 전 확인을 검증한다. D에서는 상세 조작이 차단되고 요약만 표시되는지 확인한다. 기어 신호 미수신도 확인 항목이다.
- Virtual Console의 세션이 활성 상태여야 기어 변경이 반영될 수 있다. 필요하면 콘솔을 열거나 `tools/vconsole.sh keepalive`를 실행한다.
- 경로 변경 시 차량 내비게이션이 앞에 표시될 수 있다. 경로가 반환되고 앱에 돌아온 뒤 안내가 갱신되는지 확인한다.
- 차량 앱이 사용자 10에서 실행되는 AVD에서 실행이 필요하면 `adb -s "$PLEOS_SERIAL" shell am start --user 10 -n com.silverpass.vehicle/.VehicleActivity`를 사용한다. 사용자 번호는 AVD에서 확인한 값을 사용한다.

[Pleos 에뮬레이터 설치](https://document.pleos.ai/docs/connect/guide/getting-started/application-development/setup-connect-sdk-emulator) · [Virtual Console 공식 가이드](https://document.pleos.ai/en/docs/connect/guide/getting-started/application-development/use-vehicle-emulator)
