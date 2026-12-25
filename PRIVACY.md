# RawLUX R2.0 privacy

RawLUX processes camera frames, exposure data and image adjustments on the phone. The camera uses local preferences to store lens settings and color choices. RawLUX has no advertising, analytics or app account.

## Permissions and media

- Camera access is required for the viewfinder and capture. The microphone supplies audio for video when permission is granted.
- The gallery can use media access to show previous captures. Saved files normally go to `DCIM/RawLens`. Exports, videos, DNGs, saved bursts and sidecar files can contain camera and capture metadata.
- Optional geotagging adds location data to supported photos and videos. Check metadata before sharing files. Imported settings may change capture preferences.
- Motion sensors support leveling, frame selection and stabilization. Some video and sidecar formats store motion data with a capture.
- Notifications show progress while captures are processed. Raw sensor data and per-shot settings can remain in app-private storage while processing is pending. Fully staged work can resume after reopening. Cancel unsaved jobs from the expanded notification. Clearing app data removes pending work.
- Performance diagnostics are optional. If enabled, up to 100 recent LK-R measurements are kept on the device. App logging is a separate option. Check logs before sharing.
- Settings transfer is optional and can use a JSON backup or a compatible earlier RawLUX installation. Direct transfer requires a matching app signature. A backup may contain device-specific settings.

## Network access

The upstream automatic update check is disabled in this build. On supported Snapdragon phones, LK-R can automatically fetch Qualcomm QNN runtime components from Maven Central when Android reports an unmetered connection. The app verifies the downloaded files against bundled SHA-256 digests. The download service receives connection information such as the device's public IP address. This request does not include photos or audio. The code is in [QnnRuntime.kt](app/githubqnn/java/com/matthew/rawlens/QnnRuntime.kt).

Android, gallery apps, backup services and sharing destinations have their own settings. A gallery configured for cloud backup may upload saved photos independently of RawLUX.
