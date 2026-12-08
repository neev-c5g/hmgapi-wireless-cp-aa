# Source notices

The external Wi-Fi service, provider, HMG settings bridge and installation changes in this fork were adapted by blackr for the Korean IONIQ 5 Gen5W platform. The December 8, 2026 changes cover integration with HMG-API 1.1.0, NEEV USB access-point ownership and recovery, and assembly of one signed projection module. The repository's GNU Affero General Public License version 3 applies. Individual source files retain their existing SPDX notices, including the option of later versions where stated.

The wireless projection module and HMG runtime are projects of VysseCodes and the Open-HMG contributors. The build bundles the HMG runtime JSON reader in `setup.jar`. Its corresponding source is `third-party/hmgapi/engine/Json.java` from HMG-API v1.1.0. Other HMG runtime classes serve as compile-time dependencies and are supplied on the vehicle by the installed HMG-API runtime. [HMG-API upstream](https://github.com/Open-HMG/HMG-API/tree/v1.1.0) · [HMG-API notices](third-party/hmgapi/NOTICE.md) · [Wireless CarPlay + Android Auto v2.2.0](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/tree/v2.2.0)

The [project's earlier notices](NOTICE-history.txt) retain attribution to reproducepark, HMG Leafia Plus, HMG-Seogaemo and the cited HMG-API contributors for work in historical versions. The fork's root release identifies the components and changes in the current version.

NEMESIS by xwtk provides the USB dispatch and package manager. GRT47 distributes the HKG USB Wi-Fi helper and drivers separately. The local importer source and its license cover the importer. The driver package remains available from its original publisher. [NEMESIS](https://github.com/xwtk/hmg_nemesis) · [HKG 5W USB WLAN v2.0.2](https://github.com/GRT47/HKG_5W_USB_Wlan/releases/tag/v2.0.2)
