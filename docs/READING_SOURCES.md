# Who can put a reading into GCM Reader

GCM Reader is a personal glucose viewer and **not a medical device**.

| Way in | Who can use it today | With "Only take readings from apps I allow" on |
|---|---|---|
| xDrip+ broadcast (`XdripBroadcastReceiver`) | **Any app on the phone.** It can send a made-up value, time, trend and source name | Only an app that Android names and the user has allowed. Anything else is refused before it is read |
| Import history (`JugglucoHistory`, `127.0.0.1:17580`), also tried by itself when the app opens | **Any app on the phone** that answers on that port first | Refused, both by itself and with the button. Android does not tell an app who answers on a port |
| Direct sensor (`OttaiBleReader`) | The sensor, over Bluetooth, with its own keys. No other app | Not changed, never refused |
| Restart after reboot (`BootReceiver`) | Android only: other apps may not send this message. It carries no reading | Not changed |
| Opening the app (`MainActivity`) | Any app can open the screen. It reads nothing from the caller | Not changed |
| Background service, log sharing (`SensorService`, `FileProvider`) | Closed to other apps. Log sharing only sends out | Not changed |
| Windows app | Reads the web address that the user types, over Wi-Fi. It does not check who answers | Not changed: the switch is in the Android app only |

## The switch is off by default

Off, everything works as before. On, this **can stop**:

- **All readings through JugglucoNG or xDrip+ on Android 13 or older.** Android does not name the sender there.
- **The same on Android 14 and later, unless the sending app shares its name.** Whether JugglucoNG and xDrip+ do has not been checked: `[VERIFY on a phone]`. If they don't, the switch suits only someone who reads the sensor directly.
- **Import history**, always.

The app says how many readings it refused. After 15 minutes without a new reading the last value goes stale, as before.

## How an app gets allowed

With the switch on, a refused app that Android names appears in the card with an **Allow** button. No app is on the list to start with.
The check uses the package name that Android vouches for. If an allowed app is removed and another app is installed under the same name, that app is accepted too.

## Known, and not changed

While the switch is off, a made-up reading that arrives less than 30 seconds before a real one keeps the real one out (`ReadingRepository.merge` keeps the first).
