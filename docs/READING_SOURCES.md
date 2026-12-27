# Where readings come from, and which ones are shown

GCM Reader is a personal glucose viewer and **not a medical device**.

## 1. Who can put a reading into the app

| Way in | Who can use it | With "Only take readings from apps I allow" on |
|---|---|---|
| xDrip+ broadcast (`XdripBroadcastReceiver`) | **Any app on the phone** | Only an app that Android names and the user has allowed. Anything else is refused before it is read |
| Import history (`127.0.0.1:17580`), by the button and by itself when the app opens | **Any app on the phone** that answers on that port first | Does not run, either way. Android does not tell an app who answers on a port |
| Direct sensor | The sensor, over Bluetooth, with its own keys | Never refused |
| Restart after reboot, opening the app, background service, log sharing | None of them takes a reading | Not changed |
| Windows app | Reads the web address its user types. It does not check who answers | The switch is in the phone app only |

The top of the screen says where the current reading came from: **From the sensor**, **From another app** or **Imported**. A name that another app gives itself is shown lower down, as "it calls itself".

## 2. The switch

Off until the user chooses. While it is off, the screen says "Readings from other apps on this phone are being accepted."

The choice is stored in two places. If one is lost or damaged, the switch counts as **on**, other apps and import are refused, and the screen asks the user to choose again. If both are lost at the same moment, the app cannot tell this from a new installation, and the switch is off, with the line above on the screen.

On, this **can stop**:

- **All readings through JugglucoNG or xDrip+ on Android 13 or older.** Android does not name the sender there.
- **The same on Android 14 and later, unless the sending app shares its name.** Not checked for JugglucoNG or xDrip+: `[VERIFY on a phone]`.
- **Import history**, always.

A refused app that Android names appears with an **Allow** button. The check uses the package name. If an allowed app is removed and another is installed under the same name, that app is accepted too.

## 3. Which reading is the main number

1. **While the directly connected sensor has a fresh reading, that reading.** Nothing from another app or an import can replace it or sit above it, whatever its time.
2. Only without a fresh sensor reading: the newest reading from any source, with its label.
3. Neither: dashes.

**Fresh** is the app's own rule, the same everywhere: not later than now, and not older than **15 minutes** (`Glucose.STALE_MS`). The notification carries sensor readings only.

**When the sensor has stopped.** Once this phone has had a reading from a sensor of its own, and the last one is no longer fresh, the screen says so at the very top, for as long as that is so and with the switch in either position: **"No reading from the sensor since 14:05, 22 minutes ago"**.

| | Switch off, another app is sending | Switch on, or nothing else is sending |
|---|---|---|
| Top of the screen | White words on red, then the header in grey, not in the app's colours | The same |
| The number | Smaller, dark, in a white box, under **"From another app. Not checked against the sensor."**, with its own time and age | Dashes, and "There is no current reading." |
| Notification | The same words. The sensor's last number is gone, and another app's number is never there | The same |

- It is known after a restart too: the last reading is looked up in all that is stored, however old.
- **After a restart of the phone it does not wait 15 minutes.** The last reading before the restart does not count any more, so at once, and until the sensor's next reading, the top says **"Waiting for the sensor since the phone was restarted"**. A number from another app is there only in the white box, as in the table. When the sensor's last reading is over 15 minutes old, the usual words with its time take over. The sensor's next reading always takes the top, also when another app was quicker.
- Someone who only uses another app never sees it. Someone who changed from a sensor on this phone to another app **does**, until they say that they use no sensor any more (below), or the sensor's readings are cleaned up.
- After a clock set back by more than 5 minutes, the time of the last reading cannot be told. Then it says "No reading from the sensor since this phone's clock was changed".
- There is no sound and no alarm. The notification looks at the time each minute, and when the screen goes on. While the phone sleeps it can be late.

**When the stored readings are lost.** Android deletes a storage file that it finds damaged, and starts an empty one. Whether this phone has a sensor is therefore noted apart from the readings, twice: in the app's settings and in a small file (`SensorNote`). The signs are asked in this order:

| Sign | The app takes it that |
|---|---|
| The user said that no sensor is used, and none was set up or started after that | There is none |
| Readings from a sensor are stored, or were noted | There is one |
| A sensor is set up on this phone, or the user taps **Start reading**, with or without a reading from it | There is one, from that moment. A restart of the phone does not count as a tap |
| The rest of the note | As noted |
| Readings from other apps are stored, and nothing was noted (an older version) | There is none |
| Nothing at all: the first start | **It asks** (below) |
| Nothing is left, but the app was used before | **It cannot tell, and acts as if there is one** |

If the two halves of the note differ, the one that warns wins.

**What the top says.** Readings gone: "Waiting for the sensor. No reading from it is stored on this phone any more". Set up, no reading yet: "Waiting for the first reading from the sensor". Cannot tell: it says so, and the button below reads "I do not use a sensor on this phone". In all of them another app's number shows only in the white box.

**The first start.** A card asks once: "Does this phone read a glucose sensor directly?" It is not a dialog: a number that comes in shows above it, in the white box. "Yes" and "Not sure" act as if there is a sensor. "No" shows other apps' numbers in the usual size, until a sensor is set up. "Clear storage" in Android's settings and a new installation are first starts.

**"I no longer use a sensor on this phone"** is a button under the message. After a second tap the message goes. It never goes by itself. The next reading from a sensor brings the rule back.

**The time the screen works with.** The screen keeps no time of its own. It reads the clock each time it is worked out: every 2 seconds in front, and at once when the app comes to the front, the phone wakes or is unlocked, or the clock is changed. The last check is in the drawing: a picture worked out for a time over 5 seconds ago is not drawn, only dashes (`ScreenTime`). This covers the number, the chart and Time in Range, on the phone and on Windows.

**The picture Android keeps** of a screen that leaves the front, for its list of recent apps and for the first moment when the app is opened again. The app cannot change it later, so Android is told to keep none (`keepNoPicture`):

| Android | How | What it costs |
|---|---|---|
| 13 and later | `setRecentsScreenshotEnabled(false)`, made for this | Nothing: screenshots still work |
| 8 to 12 | The window is marked secure (`FLAG_SECURE`) | No screenshots of this app, and it does not show on a cast or shared screen |

Tested: which of the two is asked for on each version, and that the only screen asks before it draws. That Android does what its documents say is not tested. There is no third way behind these two.

**The chart's figures and Time in Range** go by the period they cover (3, 8, 12 or 24 hours, or today):

- The sensor gave at least one reading in the period: only the sensor's readings are used. The others are left out, the screen says how many, and the chart draws them apart as grey rings with a legend. The finger cannot pick them.
- It gave none: the readings there are, and the screen says "Rests on readings from another app, not on the sensor", or "imported".

**How much of the day Time in Range rests on** stands beside it: "From readings covering 31% of the day so far". It counts the readings that the figure uses. Each covers the time after it until the next one, for 15 minutes at most: as long as the app would show it as the current one. It is rounded down. There is no limit below which the percentage is hidden: that is for Mohamed to decide. The app shows no average.

## 4. Readings from outside the app, dated later than the phone's clock

This rule (`ReadingTime`) is for another app and for imports. **It never applies to a reading this phone took from the sensor**, see section 5. The tolerance is **5 minutes**.

| Reading | What happens |
|---|---|
| More than 5 minutes ahead | Not accepted and not kept. The screen says how many, and to check the phone's date and time |
| Up to 5 minutes ahead | It came in now, so it was taken by now: dated now, and shown at once. Several in one import move back together |
| Already stored, more than 5 minutes ahead | Set aside: kept, not shown, and the screen says so. The user can open the list: time, value, source, and why |

**The notice can be hidden, the readings stay.** "Hide the notice, keep the readings" takes away the notices about stored readings that are dated later than the clock, from other apps and from the sensor. The list of them stays on the screen. It is remembered on the phone, and one more such reading brings the notice back. The notices that the clock and the sensor disagree, and that new readings are not accepted, cannot be hidden.

**Several in a row.** The last one to arrive is on top. If they arrive faster than they are dated, the earlier ones move back, so that they stay as far apart as their source says. The very same reading again is not new. This goes for the sensor too.

**When another app sends a reading that is dated too late to accept,** what other apps sent before no longer counts as current, because something newer exists. It stays in the chart. The screen shows dashes and says why. The sensor's number is not touched.

When a sensor reading and one from another source are less than 30 seconds apart, the sensor's is kept. Between other sources, a broadcast that is later and differs by more than 0.5 mg/dL is kept beside the first.

## 5. The sensor and a wrong phone clock

**Where a sensor reading's time comes from.** The sensor counts its own running time. Added to its start time, that gives the sensor's time. A live reading uses it when it is within 5 minutes of the phone's clock, and the phone's clock otherwise. At that limit the two can take turns: a new live reading that would be dated before the last one is dated now. It is never dated later than now, because it was taken by now. Older records from the sensor's memory are dated back from the live one.

| Clock | What happens |
|---|---|
| Up to 2 minutes apart from the sensor | Normal, no message |
| More than 2 minutes apart, behind or ahead | **Every sensor reading still shows.** The screen says by how much the phone and the sensor disagree, and to check the date and time. So does the notification, in short |
| Set back by up to 5 minutes, app open or closed | An ordinary correction. Nothing is set aside. All readings that could be current move back by as much, so the last one stays on the screen, not younger than it is, and the next one follows it |
| **Phone restarted** | Nobody can tell what the clock did meanwhile. No stored reading counts as current. The screen shows dashes and says why, and that the last reading is in the chart, until the next reading. If the clock is known to be behind as well, it does not say so, because the last one may be dated later than now |
| Another time zone, daylight saving | Changes no reading: times are stored without a time zone |
| Set back by more than 5 minutes | Nothing stored counts as current until a new reading comes, and the screen says why, because a reading from yesterday at this hour would pass for the current one. Sensor readings later than the clock stay stored, and the screen says how many. They are back by themselves when the clock is right |
| Set ahead | Old readings go stale. New sensor readings show. Nothing is deleted |

- The message compares two clocks and cannot tell which one is wrong. If the start time that Ottai gives for a sensor is off, the message shows although the phone is right. `[VERIFY with a live sensor]`
- **How a clock change is seen while the app runs:** the clock moved by over 10 seconds more, or less, than the time that really passed since the last look. The phone counts that time apart from its clock. The last look is stored, so this also works when the app was closed.
- **A restart of the phone** is seen by the number of starts that Android counts.
- **What another app still holds from before.** An imported reading that may be dated by the clock as it was goes into the chart only. The same for one that was set aside and put back.
- A reading that was stored with a time later than the clock is never taken for the current one afterwards, only drawn in the chart. After a correction the screen can show dashes until the next reading, about a minute.
- **Clean-up does not trust the clock.** A clock that jumps ahead leaves a gap of days without readings. So the app counts days that **hold** readings. A reading is deleted only when 97 later days hold readings, and it is over 90 days older than the newest. The 7 spare days cover a wrong clock: only readings on more than 7 wrong dates could bring a deletion forward, by a day for each. Someone with few readings keeps them for longer.

## 6. What this does not do

- With the switch off, a made-up reading dated **now** is still accepted. It is the main number only when the sensor has no fresh reading, and then it says "From another app" or "Imported". In a period with sensor readings it is in no figure.
- If the clock was right and is set back to a wrong time, the last readings move to that wrong time too, by 5 minutes at most.
- The Windows app sees only the dates it gets. If the phone's clock was set back, JugglucoNG may give it older readings with later dates.
- With the switch off, any app can send a reading dated far ahead and so turn another app's number into dashes. It cannot do that to the sensor's.
- An allowed app can send anything.
- Sensor readings taken while the clock was wrong keep the wrong time, so for that stretch the chart is out by as much.
- A record from the sensor's memory that comes before the first live reading of a sensor whose start is unknown has no time and cannot be stored. The app asks for the memory only after a live reading.
- The list of readings set aside has no way to delete them.
