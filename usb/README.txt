NEEV 동글 무선 프로젝션 1.0.0 - USB 설치 파일
(NEMESIS 목록 이름: "NEEV 동글 무선 프로젝션 (Korea Projection 기반)")
Korea Projection 1.8.2 (StopDragon, AGPL-3.0)의 외장 동글 AP 서비스를 그대로 쓰고,
HMG-API 무선 모드(Open-HMG wireless-carplay-aa 2.2.0)에 KP의 동글 연동 코드를 옮긴 2.5.0을 함께 넣었습니다.

대상: NEEV.KOR.*.260902 (국내 아이오닉 5 Gen5W), NEMESIS 1.17.3 / HMG-API 1.1.0 기준
상태: PC에서 빌드·서명 검증만 했습니다. 실차 미검증입니다.

설치 전 (주차 상태에서)
1. HMG-API 앱에서 "IONIQ 5 USB Wireless Projection"(neev-usb-wifi), 그리고 다른 키로 서명된
   wireless-carplay-aa(Korea Projection 버전 등)가 있으면 삭제 → Apply changes → 재부팅
2. NEMESIS에서 korea.projection이 있으면 삭제 (같이 설치 불가)

설치
3. 내비 화면이 다 뜬 뒤 USB를 꽂고 설치 질문에 60초 안에 "예"
4. USB를 빼고 3~5분 기다려 "설정을 마쳤습니다"가 뜨면 재부팅 (RESET 버튼 또는 NEMESIS 재부팅)
5. 상태 화면 "고급"에서 "USB Wi-Fi 동글 사용"을 켜고, 시동 끈 상태에서 동글을 꽂은 뒤 시동

복구
- NEMESIS에서 이 패키지 삭제(설정 원복 스크립트 실행) → HMG-API에서 wireless-carplay-aa 삭제
  → Apply changes → 재부팅

출처·라이선스: packages 안 zip의 NOTICE-neev.md, BUSYBOX-LICENSE.txt
