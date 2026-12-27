package com.aes.gcm.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build

/**
 * Android keeps a picture of a screen that leaves the front, for its list of recent apps and for the first moment when
 * the app is opened again. Nothing in the app can change that picture later, so an old number would stay on it as
 * "just now". So Android is told to keep none:
 *
 *  - Android 13 and later: a setting for exactly this. Screenshots by the user still work.
 *  - Android 8 to 12: [secure], which marks the window as secure. Android then leaves its content out of every
 *    picture, so the user can take no screenshot there, and the app does not show on a cast or shared screen.
 *
 * [sdk] is a parameter so that a test can go through all versions.
 */
@SuppressLint("NewApi") // lint cannot see that sdk is the version of this phone
internal fun keepNoPicture(activity: Activity, sdk: Int = Build.VERSION.SDK_INT, secure: () -> Unit) {
    if (sdk >= 33) activity.setRecentsScreenshotEnabled(false) else secure()
}
