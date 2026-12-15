# blackr.wifi.dongle — USB Wi-Fi 동글 드라이버 (NEMESIS 패키지)

Gen5W tcc803x(국내 260902) 헤드유닛에서 USB Wi-Fi 동글(RTL8812BU/8822BU)을 wlan0으로 올리고,
HMG-API 무선 CarPlay/AA용 AP를 동글에 직접 띄우는 NEMESIS 패키지입니다.

## 0.1.6 (2026-12-15)
- AP는 카플레이·안드로이드 오토 연결 여부와 상관없이 켜 둡니다.
- 주차 판정을 바꿨습니다. 이번 부팅에서 차 전원이 on에서 꺼짐으로 전환된 뒤(순정 굿바이 애니메이션 시점),
  P단에서 문이 열릴 때만 AP를 끄고, 전원이 다시 on이 되면 바로 되살립니다. 차가 꺼진 상태로 부팅해
  타면서 문을 열고 닫는 것은 무시합니다. HMG-API의 "parked" 이벤트 마커(/data/local/tmp/wifi-ap-parked)는
  더 이상 따르지 않습니다(부팅 직후에도 발동해 AP가 한 부팅 내내 꺼지는 문제가 있었음).
- 동글이 USB에서 빠져 wlan0이 사라지면 커널·logcat·차 상태를 /data/nemesis/logs/blackr.wifi.dongle/drop-N.txt에
  남깁니다(부팅당 최대 3개, 최근 10개 유지).
- 실차(NEEV.KOR.0000.V039.001.260902, NEMESIS 1.17.3, HMG-API 1.1.0) 설치 및 부팅 직후 AP 유지 확인.
  시동 끄기→P단 문 열기 동작은 실차 미확인.

## 빌드
    sh build.sh blackr.wifi.dongle "USB Wi-Fi 동글 드라이버" 0.1.6 out/blackr.wifi.dongle-0.1.6.zip

## 라이선스
drv/88x2bu.ko는 GPL-2.0이며 출처와 소스 위치는 drv/NOTICE.txt에 있습니다.
