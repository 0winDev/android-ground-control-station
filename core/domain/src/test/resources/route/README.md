# Route reference data

| File | Origin | What it proves |
|---|---|---|
| `storage.csv` | A mission uploaded to ArduCopter SITL and downloaded again by pymavlink 2.4.50 (`tools/sitl/mission_storage.py`, version in the file) | ArduCopter cuts altitudes to whole cm in float32 and holds to whole seconds (REQ-058) |
