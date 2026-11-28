# ServerConnectivity

### What it answers
"Can the server be used right now?" It is the one place that decides, so that everything that must not wait for a connection that is not there (lists, the reader, the library, the cloud icon) gives the same answer.

### What it goes by
In this order:
1. The user's **offline mode** → `OfflineMode`.
2. No **network** on the device → `NoNetwork`.
3. The server has stopped answering (`ServerReachability.isUnreachable`, which lasts a minute, ends when any call gets an answer, and is dropped when the connection changes) → `ServerUnreachable`.
4. Otherwise `Connected` (it answered), `Checking` (a check is running) or `Unknown` (not tried yet).

`ServerConnection.isUnavailable` is true for the first three. A server that has not been tried counts as usable: the answer is only no when there is a reason.

### Use
- `canUseServer()` before asking the server; when it is false go on with what is on the device (downloads, the kept copy, the cache).
- `state` (a flow) and `current()` to show or react to the link, e.g. `rememberServerConnection()` for the cloud icon.
- `deviceOnline()` for work that waits and retries by itself (downloads, the progress sync): it should not be held back by a server that was only briefly out of reach.

### Where it comes from
`AppContainer` makes one from the `NetworkMonitor` and the `ServerReachability` it owns; `SessionContainer.connectivity` hands it out. The clients report what happens to their calls to the same `ServerReachability` (`KavitaApis`, `GrimmoryServers`), so the app learns about the server from its own traffic.
