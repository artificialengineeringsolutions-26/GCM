# GCM Reader test plan

GCM Reader is a personal glucose viewer. **It is not a medical device**, and no test in this plan
turns it into one. The plan proves that what the screen shows equals what the sensor path delivered.

Rules for every test:

- Recorded or simulated data only. Never a live sensor, never a real account.
- No real readings, account details, sensor IDs or logs in the repository, in CI output or in reports.
  Fixtures use made-up values and made-up IDs.
- A test that touches sensor start, the Ottai sign-in or the reading filters must first pin the
  present behaviour, then change nothing, unless Mohamed has approved the change.
- The app gives no dosing or treatment advice. The line "Not a medical device. Check with a
  finger-prick meter or the official Ottai app before treatment decisions." stays on the home screen
  (Android `HomeScreen.kt`, Windows `Main.kt`) and in the README. Test S-1 guards it.

Status words: **Have** = an automated test exists today. **Add** = to be written. **Hand** = manual
check on a phone with simulated broadcasts.

## 1. Reading paths

| Path | Entry point | Leaves as |
|---|---|---|
| A. xDrip+ broadcast (JugglucoNG or xDrip+) | `XdripBroadcastReceiver.onReceive` → `parse` | `Reading(time, mg/dL, trend name, "juggluco-broadcast")` |
| B. History import (127.0.0.1:17580, Nightscout format) | `JugglucoHistory.fetch` → `parse` | `Reading(…, "juggluco-history")` |
| C. Direct Ottai M8 over Bluetooth | `OttaiBleReader` → `OttaiParser` → `OttaiFormula` → `OttaiOutputFilter` → `SensorService.onSamples` | `Reading(time, mg/dL, trend = null, "ottai-ble")` |

All three end in `ReadingRepository.addAll` → `merge` → SQLite (90 days) and the 3-day list the
screen draws from.

## 2. Tests

### A. xDrip+ broadcast

| ID | What is proved | How | Status |
|---|---|---|---|
| A-1 | A value outside 10 to 700 mg/dL, or NaN, is dropped | `GlucoseTest.broadcast_rejectsNonsense` | Have |
| A-2 | Missing timestamp uses the phone clock; a timestamp more than 5 min ahead is dropped | `EntryPointsTest`, through the real receiver | Have (new) |
| A-3 | Blank trend becomes "no trend", a named trend is kept unchanged | unit test on `parse` | Add |
| A-4 | A broadcast with the wrong action is ignored; the right one stores exactly one reading | Robolectric test of `onReceive` with a fake Intent | Add (needs Robolectric) |
| A-5 | Backfill: 30 broadcasts with old timestamps arrive out of order; the list ends sorted with no duplicates | unit test on `ReadingRepository.merge` | Add |
| A-6 | End to end on a phone: `adb shell am broadcast -a com.eveningoutpost.dexdrip.BgEstimate --ed …BgEstimate 123 --el …Time <ms> --es …BgSlopeName Flat -n com.aes.gcm/.source.XdripBroadcastReceiver` shows 123 → (the `--ed` double flag depends on the Android version: check `adb shell am help` on the test phone first) | by hand, simulated values | Hand |

### B. History import

| ID | What is proved | How | Status |
|---|---|---|---|
| B-1 | Nightscout entries parse; non-sgv rows, "NONE" trends and out-of-range values are dropped; result is oldest first | `GlucoseTest.history_parsesNightscoutAndXdripEntries` | Have |
| B-2 | The address keeps a token and gains `http://` when missing | `GlucoseTest.buildUrl_keepsTokenAndAddsScheme` | Have |
| B-3 | Server down, HTTP 500, empty array, malformed JSON: no crash, a plain message, nothing stored | unit test with a local `com.sun.net.httpserver.HttpServer` on a free port | Add |
| B-5 | A reading dated later than the clock never shows and never hides a real one, at every way in and when already stored (a made-up 100 over real 50, 49, 48) | `EntryPointsTest.futureReading_*` | Have (new) |
| B-6 | The clock is wrong, ahead or behind: nothing old shows as current, nothing is deleted, the user is told | `EntryPointsTest.clock*` | Have (new) |
| B-8 | A fresh sensor reading is the main number, whatever another app sends (100 every 10 seconds over a real 50) | `EntryPointsTest.madeUpHundred*`, `anotherApp_*` | Have (new) |
| B-9 | A wrong clock deletes nothing, and an old reading never passes for the current one | `EntryPointsTest.clock*`, `cleanUp_*` | Have (new) |
| B-10 | Phone clock 1, 3, 5, 10 and 60 minutes and a day behind and ahead: every live sensor reading shows, with the warning above 2 minutes (none at 2:00.000, there at 2:00.001, `disagreement_isTold*`); history keeps every record | `EntryPointsTest.wrongPhoneClock_*`, `clockSetWrong*`, `historyFromTheSensor_*`, `warmup_*` | Have (new) |
| B-11 | Other apps' readings are in no figure of a period with sensor readings | `EntryPointsTest.madeUpHundredEveryTenSeconds_isInNoFigure`, `figures*`, `eachPeriod_*` | Have (new) |
| B-12 | The sensor stops: said at the top and in the notification from minute 16, in both switch positions, another app's number named as such; it comes back; never seen; restart up to 80 days later | `EntryPointsTest.sensorStops_*`, `sensorNeverSeen_*`, `appRestartedWhileStopped_*`, `oldReadingsFromTheSensor_*`, `sensorStopped_*` | Have (new) |
| B-13 | Clock set back 5 and 11 seconds, 1, 3 and 5 minutes, app open or closed; time zones and daylight saving; for a sensor user and for a user of another app only: nothing set aside | `EntryPointsTest.clockCorrectedBack_*`, `timeZoneAndDaylightSaving_*` | Have (new) |
| B-15 | After 16 minutes, 3 hours and 3 days of sleep the picture from before is not drawn, and the new one has no current number and says that the sensor has stopped | `EntryPointsTest.afterSleep_*`, `aPictureIsDrawn*`, `clockChangedInSleep_*` | Have (new) |
| B-16 | Clock back 0, 11 s, 1, 5, 10 and 60 minutes and 5 minutes ahead; app open, app closed, phone restarted; sensor or another app; a reading each minute or each 5: looked at every 10 seconds, the number is always the last that came in, and never said to be younger than it is | `EntryPointsTest.clockSetBack_the*`, `phoneRestarted*` | Have (new) |
| B-17 | "I no longer use a sensor on this phone" clears the message, also after restarts; the next sensor reading brings it back | `EntryPointsTest.noSensorAnyMore_*` | Have (new) |
| B-19 | Phone restarted, switch off, another app quicker than the sensor: its number only in the marked form until the sensor's next reading. The app killed and reopened; the clock changed across the restart, 11 seconds to a day, both ways; switch on; a user of another app only | `EntryPointsTest.phoneRestarted_*`, `madeUpHundredEveryTenSeconds_withARestartInTheMiddle_*` | Have (new) |
| B-20 | Android is told to keep no picture of the screen, on each version | `EntryPointsTest.recentApps_*` | Have (new) |
| B-21 | On a phone with Android 13 or later, and on one with 8 to 12: leave the app with a number on it, open the list of recent apps, now and 20 minutes later. No number on the card. Then open the app from there and film the first second | By hand | Hand |
| B-22 | The notice about wrongly dated readings can be hidden, stays hidden, comes back for one more; nothing is deleted | `EntryPointsTest.wronglyDated_*` | Have (new) |
| B-23 | Time in Range says how much of the day its readings cover | `EntryPointsTest.timeInRange_*`, `covered_*` | Have (new) |
| B-24 | The storage file is missing, empty, damaged at any use, or from an older version, for a sensor user and for a user of another app only; the note lost too, or half of it | `EntryPointsTest.storage*`, `halfOfTheNote*` | Have (new) |
| B-25 | Readings in a row, falling and rising, dated up to 5 minutes ahead (sensor: 30): the last to arrive is on top, none is lost. From another app 30 minutes ahead: not accepted, and the old number goes | `EntryPointsTest.inARow_*`, `anotherAppsClock*`, `sensorAndPhone*` | Have (new) |
| B-26 | At no moment while the readings are loaded is another app's number there without its mark; after a clock change the text does not point to the chart | `EntryPointsTest.atNoMoment_*`, `clockSetBack_doesNotSay*` | Have (new) |
| B-28 | A sensor that is set up counts at once, before its first reading: after "no", "not sure", no answer and an older version; the app killed; the phone restarted; "I do not use a sensor" after it, and another sensor after that | `EntryPointsTest.sensorSetUp_*`, `startReading*` | Have (new) |
| B-29 | The first start asks once, and a reading shows meanwhile, marked. Yes, No, Not sure | `EntryPointsTest.firstStart_*`, `notSureOrYes_*` | Have (new) |
| B-30 | The two halves of the note differ, all 49 pairs: the one that warns wins | `EntryPointsTest.halvesOfTheNote*` | Have (new) |
| B-27 | On a phone: replace `readings.db` in a debug build by an empty and by a damaged file, and open the app | By hand | Hand |
| B-18 | On a phone: leave the app open, stop the sensor, let the phone sleep 20 minutes and overnight, wake it, and film the first second | By hand | Hand |
| B-14 | How the stopped state looks: the red words, the grey header, the white box, large system text; the notification after a night asleep | By hand on a phone with a live sensor | Hand |
| B-7 | The source switch at the real receiver and import, also when its setting is lost or damaged | `EntryPointsTest`, `SourceCheckTest` | Have (new) |
| B-4 | The same reading arriving by broadcast and by history is stored once | `GlucoseTest.merge_dropsNearDuplicatesAndSorts` (30 s window) | Have |

### C. Direct Ottai M8

| ID | What is proved | How | Status |
|---|---|---|---|
| C-1 | Frames decode to records (number, raw current, temperature) | `OttaiParserTests` (18 tests, made-up frames) | Have |
| C-2 | Record → mmol/L follows the calibration formula | `OttaiFormulaTests` (10) | Have |
| C-3 | Impossible readings are rejected (not finite, zero or below, above the ceiling, raw current too low, temperature out of range) | `OttaiOutputFilterTests` (8) | Have |
| C-4 | Decrypt, sign and key handshake helpers | `OttaiCryptoTests` (8), `OttaiBleAuthTests` (11), `OttaiNetSecurityTests` (18), `OttaiRegionalTransportTests` (22), `OttaiMethodDefaultsTests` (5) | Have |
| C-4a | On Android 13 and later, the "write accepted" value the reader checks is the same number as before the lint fix | `OttaiBleStatusTests` (1) | Have (new) |
| C-5 | A recorded session replays to the same readings every time: feed a file of made-up encrypted frames through parser → formula → filter and compare with a golden list | new `OttaiReplayTest` with a fixture built from made-up keys | Add |
| C-6 | Sample time: live sample uses sensor time when within 5 min of the clock, else the clock; history uses stream start + record number × interval | extract `sampleTime` into a pure function first (no behaviour change, pinned by test) | Add, needs approval (touches reader) |
| C-7 | Warm-up readings are never shown | unit test on `OttaiConstants.isWithinWarmup` edges | Add |
| C-8 | mmol/L ↔ mg/dL round trip: a sensor value in mmol/L shows as the same mmol/L figure on screen. Today the reader multiplies by 18.0 (`OttaiBleReader.MGDL_PER_MMOL`) and the screen divides by 18.0182 (`Glucose.MGDL_PER_MMOL`), so the test must first record how far apart the two can be (expected: at most 0.1 mmol/L after rounding) | table test over 2.0 to 25.0 mmol/L in 0.1 steps | Add; the choice of one factor is Mohamed's |

### D. What the screen shows

| ID | What is proved | How | Status |
|---|---|---|---|
| D-1 | Each of the 7 xDrip trend names has its arrow; unknown, blank, "NONE" and wrong-case names show no arrow | `GlucoseDisplayTest.arrow_*` | Have (new) |
| D-2 | Time in Range: 70 and 180 are in range, 69.9 and 180.1 are not; percentages round to the nearest whole number; an empty day shows no percentage | `GlucoseTest.stats_*`, `GlucoseDisplayTest.stats_*` | Have (3 new) |
| D-3 | "Today" starts at local midnight, not UTC midnight | `GlucoseDisplayTest.today_*` (zone fixed to Brisbane) | Have (new) |
| D-4 | "Today" on a daylight-saving change day (23 h and 25 h days) | same test with zone `Australia/Sydney` | Add |
| D-5 | mg/dL and mmol/L show the same reading (70 → 3.9, 180 → 10.0) | `GlucoseDisplayTest.format_*`, `GlucoseTest.format_mmol` | Have |
| D-6 | A reading older than 15 min is shown as stale: no value, no arrow | extract the two lines in `HomeScreen` into `Glucose.isStale(latest, now)`; test 14:59, 15:00, 15:01 | Add |
| D-7 | Chart window: for 3 h, 8 h, 12 h and 24 h, exactly the readings in `[now − span, now]` are drawn, edges included | extract `visible` filter from `GlucoseChart` into a pure function; test both edges | Add |
| D-8 | Chart scale: y top is the larger of 250 and (highest reading + 20); grid labels match the unit | pure function + test | Add |
| D-9 | Chart time labels: about four, on whole local hours (1, 2, 3, 6 h steps) | pure function + test, including a non-whole-hour zone (Adelaide, UTC+9:30) | Add |
| D-10 | Chart cursor picks the reading nearest in time to the finger | pure function + test | Add |
| D-11 | Dot colour: below 70 low, above 180 high, else in range | unit test on `colorFor` (needs Compose `Color` on the test classpath) | Add |
| D-12 | Screenshot of the home screen with a fixed 24 h simulated day, compared with a stored image, phone and Windows | Roborazzi or Compose desktop screenshot test | Add (later) |

### E. Storage and background

| ID | What is proved | How | Status |
|---|---|---|---|
| E-1 | Readings older than 90 days are deleted at start; 3 days are loaded | Robolectric test on `ReadingDb` | Add |
| E-2 | A reading survives the app being killed straight after the broadcast | Hand: send A-6, force-stop, reopen | Hand |
| E-3 | Reboot restarts the service only if direct reading was on | Robolectric test of `BootReceiver` | Add |

### S. Safety and privacy

| ID | What is proved | How | Status |
|---|---|---|---|
| S-1 | The "Not a medical device" line is in `HomeScreen.kt`, `Main.kt`, the README and the release note text | a unit test that reads the four source files and fails if the words are gone | Add |
| S-2 | No dosing words appear anywhere in the sources or strings (dose, bolus, insulin units, correction, carb ratio) | same style of test, word list | Add |
| S-3 | The share log never holds a password, token, key, e-mail, sensor ID or glucose value | unit test: point `AppLog` at a temp file, run the parser, filter and a faked cloud failure with marker secrets, then grep the file for the markers | Add |
| S-4 | No log call formats a secret: static check that no `Log.*`/`AppLog.*` argument names `password`, `token`, `secret`, `keyA`, `sessionKey` except `.length` | script in CI | Add |

Two log lines found on 24 Dec 2026 would fail S-3 as written; they are listed in the build-health
report for a decision, and are not changed on this branch.

## 3. Test data

- `app/src/test/resources/sim/day-flat.json`, `day-lows-highs.json`, `day-gaps.json`,
  `day-dst.json`: Nightscout-format files of invented readings (one a minute or one every five
  minutes) with known answers written in the file header: count, low, in range, high, TIR %.
- `ottai/replay-01.bin`: invented frames encrypted with an invented key, plus the golden list.
- Never copy a real export into the repository.

## 4. Where the tests run

- `./gradlew testDebugUnitTest`: all JVM unit tests. Runs in both workflows.
- `.github/workflows/branch-check.yml`: tests, debug build and lint on working branches (a lint error
  fails it; `docs/LINT.md` lists the accepted warnings). Publishes nothing.
- `.github/workflows/android.yml`: `main` and `feature/**`. Builds and publishes the pre-release.

## 5. Order of work

1. D-6 to D-10 (pure functions lifted out of the Compose code, behaviour pinned first).
2. S-1 to S-4 (cheap, and they guard the two rules that matter most).
3. A-2, A-3, A-5, B-3, C-7, C-8.
4. Robolectric set (A-4, E-1, E-3), once Mohamed approves the extra test dependency.
5. C-5 replay, then C-6.
6. D-12 screenshots.
