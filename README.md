# Jaagruk (prototype)

Watches the driver's face with the front camera, sounds a hooter when both eyes stay shut
for 2 seconds, and texts emergency contacts with the location if nobody taps "I'm awake"
within 10 seconds.

**It is not a certified safety device and cannot tell whether someone is fit to drive.**

## Get the APK
GitHub (no software needed): create a private repository, upload the contents of this folder
(including `.github`), open **Actions > Build APK**, then download `Jaagruk-apk`.

Or open the folder in Android Studio and press Run. The face model downloads on first build.

Install on the phone and allow "install unknown apps". Some phones block SMS permission for
apps installed this way: App info > menu > Allow restricted settings.

## Night and backup
Turn on "Night light" or a dim cabin light; the app beeps if it is too dark to see you.
The app texts every contact as soon as the alarm starts (at most once a minute). With no response in 10 seconds it calls the first one on speaker.
Ask contacts to save your number, so your text is less likely to land in spam.

## Test while parked
1. Add your own second number as a contact and test the hooter.
2. Start driving, look at the camera for one minute, then close your eyes for 3 seconds.
3. Do not tap anything: check the SMS and its map link, then wait 10 seconds for the call (SMS charges apply).
4. Try a yawn, looking down, covering the camera, glasses, and low light.

## Limits
- Monitoring continues behind other apps and with the screen off, shown by a notification. Some phones stop it to save battery: set the app to Unrestricted battery use and test it. Keep light on your face and the phone charging.
- Sunglasses and darkness stop eye detection.
- Another app using the camera (such as a video call) stops watching; the app beeps.
- Thresholds in `core/Core.kt` are starting values, not validated on real drivers.

## Trained model
Turn on recording, label alert or drowsy, export the CSV, then run `training/train.py`
(needs PyTorch). Never drive while drowsy to collect data: record parked or as a passenger.
The model only displays and logs a score. It cannot trigger or silence the alarm.
