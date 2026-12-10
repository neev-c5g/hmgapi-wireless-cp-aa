# NEEV 동글 무선 프로젝션 고지

이 NEMESIS 패키지(neev.dongle.projection)는 Korea Projection 1.8.2(https://github.com/StopDragon/korea-projection,
GNU AGPL-3.0)의 NEMESIS 패키지를 고친 것입니다. Korea Projection 공식 지원 대상이 아닙니다.

바꾼 것(2026-12-10, blackr):
- 패키지 id와 NEMESIS 경로(/data/nemesis/apps|backup|logs/neev.dongle.projection), 이름·설명
- hmgapi/wireless-carplay-aa.zip을 Open-HMG 2.2.0 기반 동글 빌드(2.5.0)로 교체하고 그 md5·버전·서명 키 uuid를 반영
- 변조 검사 목록(bin/kp-files.md5)을 새 파일로 다시 만듦, 제보 주소 변경
그 밖의 동글 처리(svc/hotspot.sh), busybox, 동글 드라이버(drv/), 상태 화면 앱(app/KoreaProjection.apk)은 1.8.2 그대로입니다.

원래 고지: svc/hotspot.sh 머리말, bin/busybox-LICENSE.txt, Korea Projection NOTICE.md.
대응 소스: HD_NV/neev-dongle-projection (공개 시 github.com/neev-c5g 저장소).
