# Notices

## NefMoto ME7 ECU Flasher
Copyright (C) Nefarious Motorsports Inc. GNU GPL v3 or later. https://github.com/NefMoto/NefMotoOpenSource

What this app takes from it (so far, phases 1–2): protocol facts from its documentation and constants –
connect addresses 0x11 / 0x01, key bytes EF 8F, the slow-init W1/W4 timing notes, 1-byte headers after slow init,
the KW1281-then-KWP2000 hand-off on 0x01 and its 1.5 s gap, the VAG meaning of ident options 0x9B (calibration id) and 0x9C (four flash-status bytes and their bits).
No NefMoto source files are copied yet. When code is ported in later phases, each file will say which NefMoto file it comes from.

## OBD Garage KKL driver
`Kline.kt` and the block handling in `Kw1281.kt` are ServerGodz Ltd's own FTDI/CH340 K-line driver from OBD Garage, released here under the GPL v3.
