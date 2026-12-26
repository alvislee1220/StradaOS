# PHEV Monitor

An Android OBD-II monitor for plug-in hybrid cars. It reads the car through an ELM327 scanner and shows the hybrid system live. English and Traditional Chinese.

| Car | State |
|---|---|
| Toyota Prius PHEV (5th generation) | Working, signals checked on a real car |
| Toyota RAV4 PHEV (6th generation) | Planned, see `RAV4_PORT.md` |

| Page | Content |
|---|---|
| Energy | 3D car with the power in and out of the battery, engine, 12 V battery, lights, tyres |
| My page | Up to 12 cards from 77, and the energy bar |
| Drive | EV range, consumption, fuel, driving tip |
| Battery | Real charge, power, every cell, health |
| Diagnostics | Fault codes and a full check by hand of the car's computers |
| Data | Every reading |
| Settings | Voice alerts, connection, dashboard % correction, units, AI explanation of codes |

Each trip is saved when the car is switched off, in `Android/data/com.alvislee.carmonitor/files/obd/trips.csv`.

The app only reads the car. The one exception is "Clear fault codes", which asks first and needs the car stopped.

## Build and install

JDK 17 and the Android SDK (platform 35) are needed.

```
gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

On Linux or macOS use `./gradlew`. Runs on Android 5.0 and later. Pair the scanner, then choose it in Settings → Connection → Scanner. "Simulated Prius (real drive)" in the same list works without a car.

## Code

`app/src/main/java/com/alvislee/carmonitor/`

| Files | Job |
|---|---|
| `Elm`, `UsbSerial`, `WifiNet`, `ScannerException` | Talking to the scanner (Bluetooth, Wi-Fi, USB) |
| `Obd`, `ObdService` | The reading loop, alerts, voice, and the service that keeps it alive |
| `Hybrid`, `Extras`, `Ecus` | Decoding the Toyota signals: battery and motors, other readings, fault codes of each computer |
| `Trip` | Trip totals and `trips.csv` |
| `MonitorActivity`, `MonitorView`, `EnergyScene`, `MyCards` | The screen: pages, 3D car, cards |
| `ObdActivity`, `ObdChart` | Large charts |
| `ObdDialogs`, `CardDialog`, `DialogBuilder`, `Ui` | Dialogs and their colours |
| `DtcInfo` | What a fault code means |
| `Pids`, `Units`, `I18n` | Names and values of standard readings, units, language |
| `PriusDemo` | The simulated car |

Texts are written in English in the code. The Chinese ones are in `app/src/main/assets/i18n/zh-tw.txt`, one per line: `English<TAB>Chinese`. A text without a line there is shown in English.

## Credit and licence

The idea comes from [StradaOS](https://github.com/lordnordic-debug/StradaOS), and the scanner connection started from its OBD code. GPL-3.0, see `LICENSE` and `NOTICE.md`.
