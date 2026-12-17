# OBD Garage Flash

A free, open-source Android companion to OBD Garage, for **Bosch ME7 engine ECUs in VW/Audi cars** (e.g. Golf Mk4 1.8T, ME7.5),
over a plain **KKL USB cable** (FTDI or CH340) and a USB-C OTG adapter.

Licence: **GNU GPL v3 or later** (see `LICENSE`). It is separate from OBD Garage on purpose: OBD Garage is closed-source,
and this app builds on the GPL-3 NefMoto ME7 flasher, so it has to be open source too.

## Status – read-only (phases 1–2)

| Phase | What | State |
|---|---|---|
| 1 | Connect (slow init 0x01, then 0x11), read ECU identity and flash status (`1A 87/88/92/94/9B/9C`) | **Built**, tested against a simulated ECU only |
| 2 | KW1281 hand-off at 0x01 (greeting, ACK, end, 1.5 s, wake again); refuses with the engine running | **Built**, tested against a simulated ECU only |
| 3 | Read the full flash and save a backup (programming session, security access, upload) | Not started |
| 4 | Checksum check of a file the user brings | Not started |
| 5 | Write (erase / download / verify) | Not started – only after phases 3–4 work on a **spare ECU on the bench** |

Never planned: immobiliser off, lock-out reset, mileage changes, EEPROM edits, making or supplying maps.
See `SAFETY.md`.

## Build

JDK 17, Android SDK 36, Gradle 8.13+.

    gradle testDebugUnitTest assembleDebug     # screenshots -> app/build/shots

## Credits

Built on the knowledge published by the **NefMoto ME7 ECU Flasher** project (Nefarious Motorsports, GPL-3,
https://github.com/NefMoto/NefMotoOpenSource) – see `NOTICE.md`. Not made or approved by Volkswagen, Audi or Bosch.
