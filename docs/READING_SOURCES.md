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

The chart and Time in Range still use the readings of **all** sources, and the chart does not mark which is which.

## 4. Readings dated later than the phone's clock

One rule for every way in (`ReadingTime`). The tolerance is **5 minutes**.

| Reading | What happens |
|---|---|
| More than 5 minutes ahead | Not accepted and not kept. The screen says how many, and to check the phone's date and time |
| Up to 5 minutes ahead | Kept, but not shown before its own time has come |
| Already stored, more than 5 minutes ahead | Set aside: kept, not shown, and the screen says so. The user can open the list: time, value, source, and why |
| From the sensor, up to 5 minutes ahead | Dated now, so it shows at once. The value is not touched. (The reader itself drops anything over 2 minutes ahead, as before) |

When a sensor reading and one from another source are less than 30 seconds apart, the sensor's is kept.

## 5. When the phone's clock is wrong

| Clock | What happens |
|---|---|
| Set ahead | Old readings go stale. New sensor readings show. Nothing is deleted |
| Set back | Readings later than the clock are set aside. Nothing stored counts as current until a new reading comes, because a reading from yesterday at this hour would pass for the current one |
| Corrected again | The list of readings set aside offers to put back those whose time has come. The app never does this by itself, because a made-up reading would come back too |

- **How a clock change is seen while the app runs:** the clock moved by over a minute more, or less, than the time that really passed since the last look. The phone counts that time apart from its clock.
- **How a clock that is behind is seen at start:** a stored reading is more than 5 minutes later than the clock. A made-up reading from an older build looks the same, so then the screen shows dashes until the next real reading.
- **Clean-up does not trust the clock.** A clock that jumps ahead leaves a gap of days without readings. So the app counts days that **hold** readings. A reading is deleted only when 97 later days hold readings, and it is over 90 days older than the newest. The 7 spare days cover a wrong clock: only readings on more than 7 wrong dates could bring a deletion forward, by a day for each. Someone with few readings keeps them for longer.

## 6. What this does not do

- With the switch off, a made-up reading dated **now** is still accepted. It is the main number only when the sensor has no fresh reading, and then it says "From another app" or "Imported". It is in the chart and in Time in Range.
- An allowed app can send anything.
- Two readings from other sources, less than 30 seconds apart: the first one stays.
- With the clock 2 to 5 minutes behind, the reader drops live sensor readings without a message, as before.
- The list of readings set aside has no way to delete them.
