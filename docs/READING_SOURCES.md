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

## 3. Readings dated later than the phone's clock

One rule for every way in (`ReadingTime`). The tolerance is **5 minutes**.

| Reading | What happens |
|---|---|
| More than 5 minutes ahead | Not accepted. The screen says how many, and to check the phone's date and time |
| Up to 5 minutes ahead | Kept, but not shown before its own time has come |
| Already stored by an older build, more than 5 minutes ahead | Set aside when the app starts: kept, never shown, and the screen says so |
| From the sensor, up to 2 minutes ahead | Dated now, so it shows at once. The value is not touched. (The reader drops anything later, as before) |

- The current value is the newest reading that is **not later than now**. After 15 minutes without one, the screen shows dashes.
- When a sensor reading and one from another source are less than 30 seconds apart, the sensor's is kept.
- If the phone's clock is changed while the app runs, the stored readings are looked at again. Real readings can be set aside when the clock was wrong. Once their time has come, the screen offers to put them back. It never does this by itself, because a made-up reading would come back too.
- Old readings are deleted 90 days before the newest reading, not before the clock, so a clock that runs ahead deletes nothing.

## 4. What this does not do

- With the switch off, a made-up reading dated **now** is still accepted and shown, marked "From another app" or "Imported".
- An allowed app can send anything.
- Two readings from other sources, less than 30 seconds apart: the first one stays.
