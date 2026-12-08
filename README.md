# 외장 USB 동글 무선 카플레이 · 안드로이드 오토

국내 아이오닉 5의 Gen5W에서 외장 USB 와이파이 동글로 무선 폰 프로젝션을 연결하는 HMG-API 모드입니다. 이 포크의 첫 버전은 **1.0.0**입니다. 대상 펌웨어는 `NEEV.KOR.0000.V039.001.260902`이며, HMG-API 1.1.0 및 NEMESIS 1.17.3 기준으로 패키지를 준비했습니다.

## 설치

1. [1.0.0 릴리스](https://github.com/neev-c5g/hmgapi-wireless-cp-aa/releases/tag/v1.0.0)에서 USB 준비 도구 `blackr-wireless-projection-1.0.0-script.zip`을 내려받아 컴퓨터에서 압축을 푸세요. Mac은 `.command`, Windows는 `.cmd`를 실행한 뒤 화면에 나온 설치 파일을 USB 최상위에 복사하세요. 준비 도구는 동글 드라이버를 [제작자의 배포처](https://github.com/GRT47/HKG_5W_USB_Wlan/releases/tag/v2.0.2)에서 받아 무결성을 확인합니다.
2. 기존 통합본 2.2.2를 사용 중이면 HMG-API에서 `IONIQ 5 USB Wireless Projection`을 삭제하세요. 세 패키지로 설치하셨다면 기존 USB Wi-Fi Dongle, USB Wireless Projection, USB Wi-Fi Projection Bridge를 삭제하세요. `Apply changes`를 누르고 내비게이션이 재부팅될 때까지 기다리세요.
3. 차량 USB에 설치 USB를 꽂고 설치를 승인하세요. 완료 후 설치 USB를 빼고 동글을 꽂으세요. HMG-API에 `IONIQ 5 USB Wireless Projection 1.0.0`이 표시되면 `Apply changes`를 누르고 재부팅하세요.

## 카플레이 다시 연결

차량의 **기기 연결**에서 페어링한 아이폰이 통화용 블루투스로 연결되어 있는지 확인하세요. 카플레이 아이콘 옆에 **다시 연결**이 보이면 그 버튼을 누르세요. 패키지가 추가한 카플레이 아이콘만 보이는 경우에는 해당 아이콘을 누르세요. 아이폰에 연결 확인이 뜨면 허용하세요.

첫 연결 요청 후 아이폰에서 아무 응답도 오지 않으면 30초 뒤 같은 버튼으로 다시 시도할 수 있습니다. 아이폰이 응답한 후에는 동의나 연결이 진행되는 동안 중복 요청을 막습니다. 시동을 끈 뒤 운전석 문을 열면 동글의 와이파이 송출을 종료합니다.

## 원본과 변경 사항

blackr가 2026년 12월 8일 Open-HMG의 Wireless CarPlay + Android Auto 2.2.0을 기반으로 외장 동글용 AP, 기기별 다시 연결, HMG-API 한국어 설정과 USB 설치 절차를 통합했습니다. 펌웨어와 설치 경로를 모사한 테스트에서 확인했으며, 이 버전의 무선 연결 성공 여부와 LED 동작은 실차 확인이 필요합니다. [원본 v2.2.0](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/tree/v2.2.0) · [원본 설명](UPSTREAM-README.md)

포크의 소스는 원본과 같은 GNU AGPL v3 조건으로 제공합니다. [라이선스](LICENSE) · [구성요소별 고지](wireless-carplay-aa/NOTICE) · [개발자 빌드 안내](PUBLIC-BUILD.md)
