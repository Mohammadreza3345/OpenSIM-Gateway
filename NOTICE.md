# Third-party notices

OpenSIM Gateway is licensed under the GNU General Public License v3.0 or later
(see [`LICENSE`](LICENSE)). It links the following third-party components.

## Runtime dependencies

| Component | Version | License | Use |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.13.1 | Apache-2.0 | Android platform helpers |
| AndroidX Lifecycle | 2.8.7 | Apache-2.0 | Lifecycle-aware components |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | Compose host activity |
| AndroidX Navigation Compose | 2.8.4 | Apache-2.0 | In-app navigation |
| Jetpack Compose (BOM) | 2024.10.01 | Apache-2.0 | UI toolkit |
| Material 3 (`material3`) | via Compose BOM | Apache-2.0 | Design system |
| Material Icons Extended | via Compose BOM | Apache-2.0 | Icons |
| AndroidX Room | 2.6.1 | Apache-2.0 | Local database |
| AndroidX DataStore | 1.1.1 | Apache-2.0 | Preference storage |
| AndroidX WorkManager | 2.9.1 | Apache-2.0 | Background jobs |
| Kotlin standard library | 2.0.21 | Apache-2.0 | Language runtime |
| kotlinx.coroutines | 1.9.0 | Apache-2.0 | Concurrency |
| kotlinx.serialization | 1.7.3 | Apache-2.0 | JSON |
| NanoHTTPD | 2.3.1 | BSD-3-Clause | Embedded HTTP server |
| NanoHTTPD WebSocket | 2.3.1 | BSD-3-Clause | WebSocket upgrade |

## Build-time only

| Component | Version | License |
| --- | --- | --- |
| Android Gradle Plugin | 8.7.3 | Apache-2.0 |
| Kotlin Gradle Plugin | 2.0.21 | Apache-2.0 |
| KSP | 2.0.21-1.0.28 | Apache-2.0 |
| JUnit 4 | 4.13.2 | EPL-1.0 |
| AndroidX Test (JUnit, Espresso, Core) | 1.2.1 / 3.6.1 / 1.6.1 | Apache-2.0 |

## Notes

- NanoHTTPD is BSD-3-Clause, which is compatible with GPL-3.0 redistribution but
  requires retaining its copyright notice. It is used unmodified.
- No GPL-incompatible dependency is linked into the distributed APK.
- Apache-2.0 components are compatible with GPL-3.0 under the standard
  interpretation used by the Android ecosystem; their notices are retained in
  this file.

If you believe a component is missing from this list, open an issue — the list is
maintained by hand and is meant to be complete.
