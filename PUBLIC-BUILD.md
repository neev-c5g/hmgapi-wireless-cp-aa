# 개발자용 USB 설치본 빌드

이 포크는 외장 USB 와이파이 동글을 사용하는 국내 아이오닉 5 NEEV 260902용입니다. USB 설치본은 HMG-API 1.1.0의 모듈 설치 절차를 사용합니다. 포크의 1.0.0은 Open-HMG 무선 프로젝션 2.2.0에서 출발했습니다. 포함된 `libcarplayidentity.so`는 해당 버전의 공식 릴리스 자산과 일치합니다. [Open-HMG 2.2.0](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/releases/tag/v2.2.0)

## 준비

- Python 3.9 이상, JDK 17, POSIX 셸, Android SDK를 설치합니다. `JAVA_HOME`은 JDK 경로, `ANDROID_JAR`은 SDK 플랫폼의 `android.jar`, `D8`은 Android 빌드 도구의 `d8` 실행 파일로 설정합니다. 기준 빌드에는 Android 플랫폼 37의 스텁과 Build Tools 36.0.0을 사용했습니다. 기기용 DEX의 최소 API는 19입니다.
- HMG-API **v1.1.0 소스**를 별도 디렉터리에 준비합니다. 빌드 도구는 그 소스의 JVM 서명 도구와 엔진 인터페이스를 사용합니다. [HMG-API v1.1.0](https://github.com/Open-HMG/HMG-API/releases/tag/v1.1.0)
- 저장소 밖에 개발자 본인의 HMG 모듈 서명키와 대응하는 `.pub` 파일을 준비합니다. 예를 들어 `projection.key`와 `projection.key.pub`를 같은 디렉터리에 둡니다. 자체 빌드는 개발자의 UUID로 서명됩니다. 다른 서명자의 기존 설치본에서 자체 빌드로 전환할 때에는 기존 모듈 삭제 후 변경 사항을 적용하고 재부팅해야 합니다.
- 완전한 USB 설치본을 만들려면 동글 공급사의 원본 `HKG_5W_USBWifi_Hotspot.zip` 또는 그 안의 `packages/usbwifi.hotspot.zip`을 별도로 준비합니다. 빌드 도구가 확인하는 내부 ZIP의 SHA-256은 `d9077ba275398c1578444fdea479a5675e21f1b36f9ad3217e57b65aeadc512b`입니다.

## USB 설치 ZIP

저장소 최상위 디렉터리에서 다음 명령을 실행합니다. 예시 경로는 준비한 파일 위치에 맞게 바꿉니다.

```sh
python3 tools/build-usb.py \
  --hmg-api ../HMG-API-1.1.0 \
  --signing-key ../keys/projection.key \
  --vendor-zip ../downloads/HKG_5W_USBWifi_Hotspot.zip
```

도구가 Java 구성요소를 컴파일하고 모듈을 서명한 뒤 모듈 서명자와 USB 설치기가 확인할 UUID가 일치하는지 검사합니다. USB ZIP에는 서명 검증용 공개 정보가 포함됩니다. 기본 출력은 `out/IONIQ5-USB-Wireless-Projection-1.0.0-USB.zip`입니다. USB 최상위에 압축을 풀면 `NEMESIS.data`, `NEMESIS.sh`, `NEEV_UNIFIED/`, `packages/`가 생깁니다.

## 서명된 모듈만 빌드

동글 공급사 파일 없이 모듈 코드를 검토하거나 서명을 시험하려면 다음 명령을 사용합니다.

```sh
python3 tools/build-usb.py \
  --hmg-api ../HMG-API-1.1.0 \
  --signing-key ../keys/projection.key \
  --mod-only
```

결과는 `out/neev-usb-wifi-1.0.0.zip`입니다. 차량에 외장 동글을 처음 설치할 때는 위의 USB 설치 ZIP을 사용합니다.

같은 소스와 서명자 UUID로 이미 `blackr-usb/build_components.py`를 실행했다면 `--components <출력 디렉터리>`로 그 결과물을 재사용할 수 있습니다. 소스나 서명자가 바뀌면 구성요소를 다시 빌드합니다. 서명은 ECDSA를 사용하므로 같은 소스를 다시 서명해도 최종 ZIP의 SHA-256은 달라질 수 있습니다.

## 배포용 코어와 USB 준비 도구

공개 배포에 사용하는 두 ZIP은 아래 명령으로 생성합니다. 코어에는 서명된 모듈과 설치기가 들어갑니다. 준비 도구는 동글 드라이버를 제작자의 릴리스에서 내려받아 체크섬을 검증하고, 컴퓨터에 설치용 폴더를 만듭니다.

```sh
python3 tools/usb-preparer/build.py --source out/IONIQ5-USB-Wireless-Projection-1.0.0-USB.zip --out out/release --online-core
```

직접 만든 버전을 배포할 때에는 준비 도구의 코어 다운로드 주소를 해당 릴리스로 설정하세요. 로컬에서 시험할 때에는 `--online-core`를 생략하고 코어 ZIP을 준비 도구 옆에 두세요.

배포본의 `setup.jar`와 `vendor-import.jar` 안에 들어 있는 DEX 바이트까지 대조하려면 위의 빌드 명령에 `--legacy-r8 <r8.jar 경로>`를 추가합니다. 두 구성요소의 원래 컴파일러는 R8 8.3.37이며, 도구가 확인하는 JAR의 SHA-256은 `900dfbc649519969fc5a4c7520d6b7355338e565fa1249874e0190b8d61b1199`입니다. 이 옵션을 생략하면 설치된 SDK의 D8을 사용합니다.
