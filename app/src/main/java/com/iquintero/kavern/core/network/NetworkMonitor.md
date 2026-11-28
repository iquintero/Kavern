# NetworkMonitor

### What it is
`NetworkMonitor` is a shared connectivity helper that exposes the current network status as a `StateFlow<NetworkStatus>` for both UI and background work. It:
- Listens to `ConnectivityManager` callbacks (INTERNET + VALIDATED) and classifies transport (wifi/cellular/ethernet/other).
- Tracks metered/roaming flags.
- Supports a manual `offline mode` flag (from `AppPreferences.offlineModeFlow`) that forces the app to behave as offline even when connectivity exists.
- Provides `isOnline()`/`shouldDeferNetworkWork()` helpers and a `buildConstraints(...)` helper for WorkManager requests that respect offline mode and metered/battery prefs.
- Debounces rapid connectivity changes by 300 ms to avoid UI/work flapping.

### Data model
`NetworkStatus` contains:
- `isOnline`: physical/validated connectivity.
- `connectionType`: Wifi/Cellular/Ethernet/Other/None.
- `isMetered`, `isRoaming`: from `NetworkCapabilities`.
- `offlineMode`: user-driven soft offline.
- `isOnlineAllowed`: derived `isOnline && !offlineMode`; use this for gating network work.

### Lifecycle
- The app has one, made by `AppContainer` (`container.network`, or `session.network` from a screen). It is not a singleton any more: anything that needs it is given it.
- It registers a `NetworkCallback` on construction and exposes a debounced `status` flow seeded with the current snapshot + offline mode.
- Call `cancel()` only if you need to tear it down manually (normally not required).

### Usage
- **"Can the server be used right now?" is not asked of this class.** Ask `ServerConnectivity` (`session.connectivity.canUseServer()`, or `.state` to observe it). It combines this class (device network and offline mode) with `ServerReachability` (whether the server has been answering), so lists, the reader and the cloud icon all agree. Read `ServerConnectivity.md`.
- Use this class directly for work that waits and retries by itself: WorkManager constraints via `buildConstraints(allowMetered, requireBatteryNotLow)` (and skip enqueueing if `status.value.offlineMode` is true), and gating downloads (`ServerConnectivity.deviceOnline()`).
- Offline mode toggle: call `AppPreferences.setOfflineMode(true/false)`; the status flow reflects it and network work will defer.

### Notes
- Logging of status is enabled only in debuggable builds when a debugger is attached (see `AppContainer`).
- Debounce is fixed at 300 ms; adjust in `NetworkMonitor` if you see flapping on specific devices.
