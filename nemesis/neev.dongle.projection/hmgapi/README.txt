이 폴더의 파일은 NEEV 동글 무선 프로젝션 자동 설정(svc/hotspot.sh의 setup_hmgapi)이 HMG-API에 넣습니다.
(Korea Projection 1.8.2의 같은 구조를 그대로 씁니다.)

- wireless-carplay-aa.zip: HMG-API 무선 모드 2.5.0 (NEEV USB dongle 빌드)
  - 바탕: Open-HMG "Wireless CarPlay + Android Auto" 2.2.0 (VysseCodes, AGPL-3.0), HMG-API 1.1.0 이상
    https://github.com/Open-HMG/hmgapi-wireless-cp-aa/tree/v2.2.0
  - 옮긴 것: Korea Projection의 HMG-API 포크(StopDragon/HMG-API korea-build, 모드 2.4.11)의 동글 연동
    AaWifi·ApAnswerLog(무선 AA가 동글 AP를 쓰게), dipo/ApCheck·Bridge.ensureHotspot(동글 부팅에는 순정 AP 켜기를 건너뜀),
    AaReady(무선 AA 준비 다시 보내기), 지원 차 목록의 국내 항목(persist.kp.wifi_dongle=1 포함)과 패치 세트 kor.
  - 이 빌드는 국내 차 지도에 없을 수 있는 훅 지점 6개를 선언하지 않습니다(Korea Projection 2.4.11과 같은 이유).
    그래서 설정 메뉴 훅·공유 카플레이 식별 API는 꺼져 있습니다.
  - 서명: blackr 키 (uuid bd5f651c-38f9-8ef4-827c-34ad706c2b5c). 다른 키로 서명된 wireless-carplay-aa(Korea Projection 판 등)가
    깔려 있으면 HMG-API 앱에서 지우고 적용·재부팅한 뒤 설치됩니다.
- maps/: Korea Projection 1.8.2가 넣던 차별 훅 지도 그대로입니다(그 차에서만 쓰임).
