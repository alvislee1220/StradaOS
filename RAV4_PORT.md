# Prius Monitor → RAV4 PHEV (6th generation): handoff

Written 26 December 2026, updated 27 December 2026 for the cleaned-up code (package `com.alvislee.carmonitor`). Read this first when starting the RAV4 version.

- **Repo:** https://github.com/alvislee1220/StradaOS
- **Start from branch:** `phev-monitor`. It has only the OBD monitor, with English code and comments. `prius-hybrid-alvis` is the older version inside StradaOS (v15).
- **State:** same functions and screens as v15. No RAV4 data exists yet.

Every RAV4 item below is marked:

- **[known]** published specification
- **[likely]** published for the 5th-gen RAV4 Prime (2021–2025), not checked on a 6th-gen car
- **[unknown]** nothing found; must be read from the real car

---

## 1. What the app does now

A small Android app (`MonitorActivity`, one drawn view, no libraries). It reads the car through a Bluetooth ELM327 scanner. It never writes to the car, except "Clear fault codes", which needs a confirmation and the car stopped.

| Page | Content |
|---|---|
| Energy 能量 | 3D car, kW in/out, engine, 12 V flow, headlights, tyres, brake light |
| My page 自訂 | Up to 12 cards from 77 choices, plus energy bar |
| Drive 駕駛 | EV range, consumption, fuel, driving tip |
| Battery 電池 | Real charge, power, 72 cells, health |
| Diagnostics 診斷 | Fault codes, manual full check of 8 computers |
| Data 數據 | Every reading |
| Settings 設定 | Units, voice alerts, connection, dashboard % correction |

Also: trip summary saved to `trips.csv`, Traditional Chinese / English, km/kWh and km/L.

## 2. The two cars

| | Prius 5 PHEV (now) | RAV4 PHEV 6th gen | Mark |
|---|---|---|---|
| Battery | 13.6 kWh | 22.7 kWh | [known] |
| Cells in series | 72 | 104 (one source only) | check on car |
| Cell capacity | 51 Ah | about 59 Ah, calculated from the two lines above | check on car |
| Engine | 2.0 L | 2.5 L, A25A-FXS | [known] |
| Drive motors | Front | Front + rear (Taiwan version) | [known] |
| System power | 223 hp class | 329 PS (Taiwan) | [known] |
| AC charging | J1772 | J1772, up to 11 kW listed abroad; check the Taiwan limit | [known] |
| DC fast charging | None | CCS1. 35 kW official, 47 kW peak seen in a Taiwan test | [known] |
| EV range | about 71 km used as the start value | 135 km (NEDC, Taiwan) | [known] |
| Battery position | Rear, under the seat | Centre of the floor | [known] |
| Real charge at dashboard 0 % / 100 % | 13.7 % / 91 % | [unknown]. An owner of the older RAV4 Prime reported 13.9 % / 90.2 % | check on car |
| Weight used for the brake light | 1650 kg | [unknown], heavier | check the registration card |

## 3. Signals: what may carry over

All requests are UDS service 22 on 11-bit CAN, 500 kbit/s. Address = request ID; the reply comes from ID + 8.

### Published for the 2021–2025 RAV4 Prime in the same format [likely]

| Address / ID | Meaning | Used for |
|---|---|---|
| 7D2 / 1F9A | Battery volts, amps | All power and energy |
| 7D2 / 10A1 | Front motor rpm, torque | Motor kW, regeneration, brake light |
| 7D2 / 1F5B | Real charge % | Battery % |
| 7D2 / 1F0D | Speed | Speed, distance |
| 7D2 / 1829, 182A | Battery temperature max / min | Temperatures |
| 7D2 / 106C | Fullest / emptiest cell charge | Battery page |
| 7D2 / 106E, 10B0 | Climate kW, booster voltage | Drive, Data |
| 7D2 / 15F7, 15F8, 111C | 12 V current, temperature, DC-DC | 12 V flow |
| 7D2 / 0103 | Odometer | Refuel distance |
| 7D2 / 1F05, 10A5, 10A8, 10B2, 10A7, 1F46, 1F49 | Coolant, inverter, converter and outside temperatures, pedal | Temperatures, cards |
| 747 / 182E | Cell voltages (96 cells on that car) | Cells |
| 750 + 2A / 1005, 1004, 2021 | Tyre pressure, temperature, sensor | Tyres |
| 7C0 / 1022 | Fuel, litres | Fuel, range |

### Extra signals the Prius does not have or does not use

| Address / ID | Meaning | Why it matters |
|---|---|---|
| 7D2 / 10A2 | **Rear motor** rpm (bytes 0–1), torque (bytes 6–7), same coding as 10A1 | Total motor power = front + rear |
| 7D2 / 1039 | Front / rear torque ratio | AWD display |
| 7D2 / 10A6 | Rear motor inverter coolant temperature | Temperatures |
| 7D2 / 1040 | Transaxle oil temperature | Temperatures |
| 745 / 1739 | **Dashboard battery %** | Could replace the manual correction. Not supported on the 2023–2025 Prius |
| 745 / 166A–166C | DC charger max power, volts, amps (known from the bZ4X only) | Fast-charging screen |
| 745 / 10D4, 161D, 161E | Charging power (known from the bZ4X only) | Charging screen |
| 747 / 1D3E | Full-charge capacity in Ah (known from the bZ4X only) | Battery health |

### Found by testing on the Prius; nothing published for the RAV4 [unknown]

| Address / ID | Meaning |
|---|---|
| 750 + 40 / 1073, 750 + 41 / 1013 | Headlight switch, any light on |
| 7C0 / 10A2 | Last three refuels |
| 745 / 1738 | Charge according to the charging computer |
| 7C4 / 1001 | Cabin temperature |
| 7D2 / 1F9A byte 1 | EV / HV / charging mode |
| 7D2 / 1F0C | Engine rpm. Standard request `010C` to the engine computer is the fallback |

### Biggest risk

The 6th generation has new electronics. Toyota has moved addresses on other new cars: the open OBDb project reports that the 2025–2026 Camry answers its hybrid computers on **7E2 / 7E3** instead of 7D2. **If 7D2 is silent on the RAV4, try 7E2 and 7E3 before anything else.** It is also possible that the car needs a newer scanner or blocks some requests. Nothing found confirms or excludes this.

## 4. What must change in the code

Files are in `app/src/main/java/com/alvislee/carmonitor/`. Search for the names; line numbers change.

| File | Prius-only part | RAV4 change |
|---|---|---|
| `Hybrid.java` | `ZERO` 13.7, `FULL` 91, `KWH` 13.6; `NEW_AH` 51 | RAV4 values |
| `Hybrid.java` | 72 cells: `cells()`, `sD`/`sID`, `load()` | Cell count from the profile |
| `Hybrid.java` | `motor()` reads one motor; `flow()` and `braking()` use it; 1650 kg | Add the rear motor; new weight |
| `Trip.java` | Start consumption 150 Wh/km | RAV4 value, higher |
| `Elm.java` | Hybrid address `7D2`/`7DA`; car recognised by 1F9A | Address from the profile |
| `Obd.java` | `readHybrid()`, `readExtras()`: IDs and addresses written in place | IDs from the profile; read 10A2 |
| `Extras.java` | Signal list; tyre limits `LOW` 30, `FLAT` 26 psi | RAV4 signals; door-label pressure |
| `Ecus.java` | 7 addresses for the full check | Find which ones answer |
| `EnergyScene.java` | Car outline, battery at the back, one motor, 12 V box at the rear right | SUV outline, floor battery, rear motor and its flow, 12 V position |
| `MonitorView.java` | Power scale 40 / 100 kW, bar 100 kW, "72 cells" title, driving tips | Scale for about 240 kW; text from the cell count |
| `MyCards.java` | 77 cards | Add rear motor and DC charging cards |
| `PriusDemo.java`, `assets/obd/prius.txt` | Replays the recorded Prius drive | Record a RAV4 drive, add a second demo |
| `res/values/strings.xml` | Name "Prius Monitor" | New name |
| `app/build.gradle` | `applicationId 'com.alvislee.carmonitor'` | Only if you want both apps on one phone: a different `applicationId`, or it replaces the Prius app and mixes its data |

`I18n`, `Units`, the settings page, trip saving, the page layouts and the ELM327 connection can stay as they are.

## 5. Recommended design

Create a branch, but **don't keep two separate copies for long**. Every later fix would have to be made twice.

1. Add one class, `CarProfile`, that holds everything in section 4 that is only a number, an address or a list.
2. Move the Prius values into it first, with no change in behaviour. Test the Prius again.
3. Add the RAV4 profile next to it.
4. Merge back, so one app supports both cars and chooses the profile by the car's replies or in Settings.

The 3D car and the rear motor are the only parts that need real new drawing and logic.

## 6. Steps

1. **Quick look (10 minutes, needs the car).** Connect the current Prius app to the RAV4, parked in READY.
   - Volts, amps, speed and tyres appear → most of section 3 carries over.
   - "Connected" but no hybrid data → address changed. Try 7E2 / 7E3.
   - Ignore EV %, range, kWh, health and cells: they use Prius numbers.
2. **Probe script.** Adapt `prius_probe.py`: section 3 signals, 7E2 / 7E3, cell count, supported-ID lists (`x000`). Read only.
3. **Logs to record:** parked in READY; a 10-minute drive with EV, HV, strong acceleration and braking; AC charging; DC charging if possible. Write down the dashboard % at a high and a low charge.
4. **`CarProfile`** with the Prius values, then the RAV4 values from the logs.
5. **Rear motor** in power, flow and brake light.
6. **RAV4 demo** from the recorded drive, so the app can be tested without the car.
7. **3D car, scales and charging screen.**
8. **Tests:** same set as v15 (random data on every page, broken replies, disconnects, one recorded drive at real speed compared with its log).

## 7. Lessons from the Prius worth keeping

- Ask **one computer at a time**. Six answering at once loses the end mark and drops the connection.
- Fix the protocol (`ATSP6`). Automatic search with the car off causes disconnects.
- The scanner is a CARLZS LAB CL-OBDII-M25B (ELM327 v1.5). It accepts one client at a time and needs about 95 ms per request.
- The body computers behind 750 need hand-made frames (`ATCAF0`) with an extra address byte.
- `x000` IDs list which IDs a computer supports. Use them instead of guessing.
- Read slow data (fuel, tyres, cells) rarely, so battery power still updates about 2–2.5 times per second.
- A signal is only "confirmed" when it was compared with something visible: the dashboard, a gauge or the odometer.

## 8. Still open on the Prius version

- Do Bluetooth, menus and voice work in the cleaned-up version on the Pixel 7 Pro?
- Which of the 8 computers answer the full check?
- Does the car give the 12 V current (watts or only "12V")?
- Does 747 / 1D3E give the capacity? See the connection log.
- Does 745 / 1738 equal the dashboard %?
- Door-label tyre pressure, to set the warning limits.
- Does the app get data while charging with the car off?
- Do daytime running lights count as "any light on"?

## 9. Rules

- Read only. No clearing codes, settings or actuator tests during development.
- Do full checks and signal searches with the car stopped.
- No pull requests or pushes to the original author's repo.
- Licence is GPL-3.0: keep `LICENSE`, `NOTICE.md` and the author's credit, and share the source if you give the app to others.

## 10. Sources

Car specifications:

- Battery, motors, CCS1, Taiwan test, battery position: https://www.mobile01.com/topicdetail.php?f=264&t=7270790
- Taiwan 35–50 kW DC, NEDC range: https://today.line.me/tw/v3/article/qoKBl5m
- 104 cells (single source): https://battgrade.com/coverage/toyota-rav4-plug-in
- 13.9 % / 90.2 % on the older RAV4 Prime (owner report): https://www.rav4world.com/threads/toyota-app-trial-period-ended-what-now.334961/

Signals:

- Published lists: https://github.com/OBDb (Toyota-RAV4-Prime, Toyota-RAV4-Hybrid, Toyota-bZ4X)
- Camry hybrid address change: https://github.com/OBDb/Toyota-Camry/pull/805
- Prius signals: own logs, 26 December 2026
