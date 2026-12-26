# Android lint: what was found, fixed and accepted

GCM Reader is a personal glucose viewer and **not a medical device**.

The first full report (branch check run 51918632970, 26 Dec 2026) had 3 errors and 19 warnings. The branch check now
fails on any lint **error**. Warnings are printed in the run log and do not fail it. A warning that is not in the
table below is new: read it, then fix it or add it here with the reason.

## Fixed

| Finding | Where | What was done |
|---|---|---|
| Error `WrongConstant`, twice | `OttaiBleReader.kt`, the two Bluetooth writes for Android 13 and later | Compared with `BluetoothStatusCodes.SUCCESS`, the name these calls return. Same number as before (`OttaiBleStatusTests`), so the reader behaves the same |
| Error `CoarseFineLocation` | `AndroidManifest.xml` | False alarm. The rule is about Android 12 and later; the permission is limited to Android 11 and older. Switched off on that one line, with the reason. No permission added |
| Warning `DataExtractionRules` | `AndroidManifest.xml` | **Real fault.** From Android 12, `allowBackup="false"` no longer stops a phone-to-phone transfer, which could copy the readings, the Ottai sign-in and the sensor keys. `data_extraction_rules.xml` keeps them on the phone. `fullBackupContent="false"` says the same for Android 11 and older. **What the wearer notices:** after moving to a new phone, sign in again and find the sensor again; old readings stay on the old phone |

## Read and accepted (18 warnings)

| Finding | Count | Why it stays |
|---|---|---|
| `GetInstance` (AES in ECB mode) | 6 | The sensor and the Ottai service define this format. Changing it would stop the app from reading the sensor |
| `ObsoleteSdkInt` | 5 | Checks for Android versions older than the app supports, and one folder name. Dead code, no effect. One is in the sensor connection, which is not touched for tidiness |
| `GradleDependency` | 3 | Newer library versions exist. Update them as a job of its own, with a test on a phone |
| `OldTargetApi` | 1 | Moving to a newer Android target changes background and Bluetooth rules. A job of its own, with a test on a phone |
| `InlinedApi` | 1 | The name of a permission, used only as a key to look up an answer. Safe on old versions |
| `MonochromeLauncherIcon` | 1 | Looks only: no themed icon |
| `ExportedReceiver` | 1 | **Known limit, not a false alarm.** The xDrip+ receiver must be open so that JugglucoNG can send readings to it, so any app on the phone could send a made-up reading. Asking for a permission could stop the real readings, so it needs a decision and a test on a phone |
