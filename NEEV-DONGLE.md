# NEEV USB 동글 무선 프로젝션 (kp-dongle 브랜치)

국내 아이오닉 5 Gen5W(NEEV.KOR.*.260902, NEMESIS 1.17.3 / HMG-API 1.1.0)에서
외장 USB Wi-Fi 동글로 무선 CarPlay·Android Auto를 쓰기 위한 개인 빌드입니다.
Korea Projection과 무관한 비공식 빌드이며, 문의는 Korea Projection이 아니라 이 저장소로 해 주세요.

상태: PC에서 빌드·서명 검증만 함. 실차 미검증.

## 구성
- `wireless-carplay-aa/` : Open-HMG wireless-carplay-aa 2.2.0(c1613c3) 기반 모드 2.5.0.
  Korea Projection HMG-API 모드 2.4.11(StopDragon/HMG-API korea-build, 85263cc4)에서
  AaWifi, ApAnswerLog, AaReady, dipo/ApCheck, Bridge.ensureHotspot과 관련 테스트(tools/kp)를 가져왔습니다.
  hook point는 KP와 같은 35개로 줄였고, CarPlay identity 공유와 자체 "wifi" 키는 뺐습니다.
- `nemesis/neev.dongle.projection/` : Korea Projection 1.8.2 NEMESIS 패키지
  (StopDragon/korea-projection v1.8.2, 8ac5bee2)의 동글 AP 서비스를 바탕으로 한 패키지 1.0.0.
  id·경로 이름, 내장 모드(MD5/버전/서명 UUID), 안내 문구만 바꿨습니다. 변경 목록은 그 안의 NOTICE-neev.md.
- `usb/` : USB 맨 위에 둘 NEMESIS.data, README.txt, BUSYBOX-LICENSE.txt
  (packages/neev.dongle.projection.zip은 nemesis/neev.dongle.projection 내용을 루트로 묶어서 만듭니다).

## 함께 들어 있는 바이너리와 원본 소스
- `nemesis/.../app/KoreaProjection.apk` : KP 1.8.2 상태 앱. 소스: StopDragon/korea-projection v1.8.2 `nemesis-pkg/app-src` (AGPL-3.0)
- `nemesis/.../drv/*/88x2bu.ko`, `8851bu.ko` : Realtek 동글 드라이버(GPL-2.0). 소스: 같은 태그의 `third-party/rtl88x2bu`, `third-party/rtl8851bu`
- `nemesis/.../bin/busybox` : BusyBox(GPL-2.0). 안내: 같은 태그의 `third-party/busybox`, `usb/BUSYBOX-LICENSE.txt`
- `nemesis/.../bin/kp-usbreset` : 소스 `scripts/kp-usbreset`

## 라이선스
이 저장소와 위 변경 사항은 원 저작물과 같이 AGPL-3.0(LICENSE)을 따릅니다.
저작권: Open-HMG 기여자(VysseCodes 외), StopDragon(Korea Projection), blackr(변경분).

## 빌드
1. HMG-API 1.1.0 SDK를 빌드하고 `OUT=$PWD/out sh <sdk>/bin/mkmodpkg.sh wireless-carplay-aa <서명 키>`
2. 결과 zip을 `nemesis/neev.dongle.projection/hmgapi/wireless-carplay-aa.zip`에 넣고
   `svc/hotspot.sh`의 MOD_MD5·MOD_VER·KP_MOD_UUID와 `bin/kp-files.md5`를 갱신
3. `nemesis/neev.dongle.projection` 안의 내용을 루트로 zip → `usb/packages/neev.dongle.projection.zip`

서명 키는 저장소에 넣지 않습니다. 다른 키로 서명하면 KP_MOD_UUID를 그 키의 UUID로 바꿔야 합니다.
