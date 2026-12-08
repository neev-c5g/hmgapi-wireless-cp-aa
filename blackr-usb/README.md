# External USB Wi-Fi components

These sources build the external Wi-Fi provider, the settings bridge shared with the wireless projection module, and the installer for Korean IONIQ 5 firmware `NEEV.KOR.0000.V039.001.260902`. The Android target is API 19. HMG-API 1.1.0 runs the services and loads the module. NEMESIS handles the USB entry point.

## Rebuild the Android components

Run the following from the fork root on a development computer. Use Python 3, JDK 17, the Android platform JAR and Android SDK Build Tools 36.0.0. Obtain the matching HMG-API runtime sources from [Open-HMG HMG-API v1.1.0](https://github.com/Open-HMG/HMG-API/tree/v1.1.0).

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_JAR=/path/to/android-sdk/platforms/android-37.0/android.jar
export D8=/path/to/android-sdk/build-tools/36.0.0/d8
python3 blackr-usb/build_components.py \
  --hmg-api /path/to/HMG-API-1.1.0 \
  --signer-uuid "$HMG_AUTHOR_UUID" \
  --out /path/to/new-component-directory
```

`HMG_AUTHOR_UUID` is the **public UUID** of the HMG module signing identity chosen for this build. The installer checks this value at install time. The build compiles the checkout's `wireless-carplay-aa/src` together with `bridge/`, resolves shared sources by their package paths and rejects conflicting copies. Use `--projection <directory>` to select another checkout of the same projection sources.

Output files are `hooks.jar`, `provider.jar`, `coordinator.jar`, `setup.jar`, `vendor-import.jar` and `coordinator-signer.txt`. The script checks for a single API-19-compatible `classes.dex` inside each JAR and runs the ignition/door, USB identity and power-evidence host tests. The two `com.hkmc.bcm` declarations under `stubs/` describe the callbacks used by the power reader and stay on the compile classpath. The head unit provides their implementations.

For byte comparison with the original release DEX entries, add `--legacy-r8 /path/to/r8-8.3.37.jar`. The two older installer helpers were compiled with D8 from R8 8.3.37, SHA-256 `900dfbc649519969fc5a4c7520d6b7355338e565fa1249874e0190b8d61b1199`. The other three components use D8 from Build Tools 36.0.0. A different author UUID changes the coordinator DEX. The package signature, file timestamps and ZIP compression are additional inputs when comparing complete archives.

## Building installation media

The release assembly uses `ap/` for the service, runtime and supported USB device IDs. `installer/launcher.sh.in` receives both the staged file-list digest and the signed module manifest digest at assembly time. `installer/prepare-ap.sh` and `installer/NEMESIS.data` are installer inputs. Use the release's USB builder for signature verification, file-list generation and assembly.

The installer imports the hardware helper and kernel drivers from GRT47's original [HKG 5W USB WLAN v2.0.2 release](https://github.com/GRT47/HKG_5W_USB_Wlan/releases/tag/v2.0.2). The expected inner NEMESIS package `packages/usbwifi.hotspot.zip` has SHA-256 `d9077ba275398c1578444fdea479a5675e21f1b36f9ad3217e57b65aeadc512b`. It is a separate input to the USB builder. The public repository contains the source for `vendor-import.jar`, which checks and imports assets from that input. The component build can run without a USB drive, external Wi-Fi hardware or a vehicle.

## Attribution

See [NOTICE.md](NOTICE.md), the [repository license](../LICENSE) and [upstream notices](third-party/hmgapi/NOTICE.md).
