# Safety rules for this app

A failed ECU flash can leave the car unable to start. The fix is usually bench recovery or a replacement ECU,
which then has to be matched to the key and immobiliser by a dealer. So:

1. **Read before write.** No write feature ships until reading the full flash and saving a backup works on a spare ECU on the bench.
2. **Allow-list.** `Kwp2000.allowed` lists every service the app may send. Phase 1: `1A`, `3E`, `82` only. Adding a service
   needs a test that proves the others stay blocked (`Kwp2000Test.writeServicesAreBlocked`).
3. **Fail closed.** Any doubt (wrong part number, flash problem bits in `1A 9C`, a blocker in byte 3, low battery, lost
   reply) = stop and say why. Never retry a write automatically.
4. **The user brings the map.** The app never makes, edits or supplies calibration data, and never "guesses" values.
5. **Never built:** immobiliser off, lock-out reset, odometer/mileage, EEPROM edits, emissions-equipment removal.
6. **Tests never touch a real car or cable.** They use `SimEcu`.
7. **Honest wording.** A remap must be declared to the insurer; removing emissions parts is illegal on the road (UK).
8. **No internet.** The app has no internet permission and sends nothing anywhere.
