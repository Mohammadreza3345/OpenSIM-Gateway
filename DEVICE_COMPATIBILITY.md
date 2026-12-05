# Device compatibility

**No device has been tested yet.** Everything below is derived from the Android
platform's documented behaviour, not from measurements on hardware. Treat it as
a guide, and check `GET /api/v1/device/capabilities` on the actual phone.

## Minimum requirements

| Requirement | Value |
| --- | --- |
| Android version | 8.0 (API 26) absolute floor; **the build targets minSdk 29 (Android 10)** |
| SIM | At least one physical SIM with an active SMS plan |
| Network | Wi-Fi or mobile data for the web panel and webhooks |
| Storage | ~60 MB installed, plus message history |
| RAM | 2 GB or more recommended (foreground service + embedded server) |

Android 10 (API 29) was chosen because it is the first version with a stable
multi-SIM `SmsManager` API (`createForSubscriptionId`) and without the older
`READ_PHONE_STATE` quirks around SIM serial numbers.

## What is likely to work

- Sending SMS via `SmsManager` on any phone with an active SIM.
- Dual-SIM selection when the OEM exposes subscription ids through
  `SubscriptionManager.getActiveSubscriptionInfoList()`.
- Reading the inbox through `Telephony.Sms.Inbox` with `READ_SMS` granted.
- Receiving SMS with the default-SMS-app role.
- Placing a call with `ACTION_CALL` (the platform dialer places it).
- The embedded server and web panel over loopback, and over LAN when enabled.

## Known OEM risks

These are platform realities, not project bugs. The app reports the capability
as unavailable rather than pretending.

| Vendor | Risk |
| --- | --- |
| Xiaomi / MIUI / HyperOS | Aggressive background killing; the foreground service needs "Autostart" and "no battery restrictions" set by the user. |
| Huawei / HarmonyOS | Background service restrictions; Google services irrelevant here, but power management is strict. |
| Samsung (One UI) | "Put app to sleep" can stop the service; exclude the app. Background SMS sending may prompt for confirmation. |
| Oppo / Realme / Vivo (ColorOS, Funtouch) | Battery optimisation kills long-running services by default. |
| OnePlus (OxygenOS) | Deep optimisation can freeze the app when the screen is off. |
| Stock Android / Pixel / AOSP | Least friction; expect the documented behaviour. |

MIUI and ColorOS in particular may require the user to allow "background
activity" explicitly. If the gateway dies when the screen locks, that setting is
the first place to look — not the app's code.

## Things no device will do

- **Two-sided cellular call recording.** Public Android APIs do not provide the
  call audio stream. Any app claiming otherwise is either using root, a
  hidden API, or recording only the microphone.
- **Answering or holding a call** without being the default dialer with a
  registered `InCallService`. This build does not implement one, so those
  endpoints return `501`.
- **Receiving SMS** without the default-SMS-app role. Android never delivers
  `SMS_DELIVER` to other apps.
- **MMS** without carrier APN cooperation; not implemented.
- **RCS.** Not supported and never advertised.

## Dual-SIM behaviour

- Sending: pass `sim.subscription_id` or `sim.slot`; the gateway maps slot to
  subscription id using `SubscriptionManager`. If the slot has no SIM, the API
  returns `409 sim_unavailable` rather than silently using another SIM.
- Calling: per-SIM placement only works when a matching `PhoneAccountHandle`
  exists; otherwise the platform picks the default. This is reported as
  `partial` in `CAPABILITIES.md`.

## Google Play

Google Play restricts `SEND_SMS`, `READ_SMS` and `READ_CALL_LOG` to a narrow set
of app categories, and a self-hosted gateway is not one of them. Sideloading the
APK from GitHub Releases is the supported distribution route. Do not expect a
Play listing.

## Testing checklist for a new device

If you want to add a device to this document, run this and open a PR with the
results:

1. Install the APK, complete onboarding, grant `SEND_SMS` and `READ_SMS`.
2. `GET /api/v1/device/capabilities` — record every value.
3. `GET /api/v1/device/sims` — does it list every physical SIM with the right
   slot and carrier name?
4. Send an SMS to your own second number. Confirm the status moves
   `QUEUED → SENDING → SENT`, and `DELIVERED` only if a report actually arrives.
5. Lock the screen for 30 minutes. Is the gateway still serving `/health`?
6. Reboot. Does the boot receiver restart the service (where the OS allows it)?
7. Turn on LAN mode and load the panel from another device on the same network.
