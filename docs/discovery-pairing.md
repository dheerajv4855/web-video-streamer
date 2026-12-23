# Device Discovery & Pairing

Phase 6 implements LAN receiver discovery and QR/token pairing in `:core:cast`
and the phone UI in `:app-mobile` (`casting/`).

## Discovery

Constants (`CastDiscoveryConstants`):

- NSD/mDNS service type: `_wvc._tcp.`
- UDP broadcast discovery port: `47890`
- default receiver control port: `8765`

### NSD/mDNS

- `NsdReceiverDiscovery` (phone side) uses Android `NsdManager` to discover
  `_wvc._tcp.` services, resolves each service, and emits
  `DiscoveredReceiver` values through a `StateFlow`. TXT attributes: `id`,
  `name`, `protocol`, `pairingRequired`. Duplicate resolves are queued and
  handled one at a time; lost services are removed.
- `NsdReceiverAdvertiser` (receiver side, for `:app-tv` in Phase 7) registers
  the same service name/type/port and attributes so phones discover it
  automatically.

### UDP broadcast fallback

- `UdpDiscoveryClient` sends `{"type":"wvc.discover","protocolVersion":1}` to
  all IPv4 broadcast addresses (`NetworkBroadcastAddresses.resolve()` plus
  `255.255.255.255`) and collects `wvc.announce` replies until the timeout.
  Replies contain `receiverId`, `name`, `port`, `protocolVersion`,
  `pairingRequired`, optional `host` (otherwise the reply source address is
  used).
- `UdpDiscoveryResponder` (receiver side) binds the discovery port, validates
  discovery requests, and replies with the announce payload.

## Pairing protocol

Pairing is QR/token based and gives the phone a persistent per-device bearer
token for the Cast Control API:

1. Receiver creates a short-lived single-use pairing ticket (default TTL 5
   minutes) via `PairingManager.createTicket()` / `createPayload(host, port)`
   and renders the `PairingPayload` as QR content:
   `wvc-pair://v1?receiverId=...&name=...&host=...&port=...&token=...&protocol=1&expires=...`
   (JSON encoding is also accepted).
2. Phone scans the TV QR (`ScanContract`/ZXing in `DevicesScreen`) or pastes
   the pairing payload/QR text in the manual-add dialog; `PairingPayload.parse`
   validates host, port (1–65535), token, and protocol version.
3. `PairingClient` posts `PairingClaimRequest` to
   `POST /api/v1/pair/claim` (no bearer required). The receiver's
   `PairingManager` validates the ticket, consumes it, creates a new
   persistent device token, stores `PairedDevice(deviceId, deviceName,
   deviceToken, pairedAt, lastSeen)`, and returns `PairingClaimResponse`.
4. Phone persists `PairedReceiver` (receiver id/name/host/port/device token)
   in `PairedReceiverStore` and uses `deviceToken` as the bearer token for
   `CastControlClient` sessions.
5. `CastControlServer` accepts both the configured master token and any
   token issued by its `PairingManager`; `PairingManager.isValidToken` uses
   constant-time comparison. Tickets are single-use and expire; re-pairing
   rotates the device token; `revokeDevice` invalidates it. An optional
   `PairingPersistence` lets the TV receiver persist paired devices (Phase 7).

Receiver endpoints added for discovery/pairing/health:

| Endpoint | Method | Auth | Purpose |
| --- | --- | --- | --- |
| `/api/v1/ping` | `GET` | none (read-only) | Returns `CastPingResponse` (`receiverId`, `receiverName`, `protocolVersion`, `pairingRequired`) for online/offline reconnection |
| `/api/v1/pair/claim` | `POST` | pairing ticket in body | Exchanges a pairing ticket for a persistent device token |

`ReceiverProbe.ping(host, port)` calls `/api/v1/ping` for the phone's
reconnect/health checks.

## Phone device list UI and reconnect logic

- `CastDiscoveryController` (`app-mobile/casting/`) combines:
  - NSD receivers from `NsdReceiverDiscovery`;
  - UDP broadcast results polled on an IO loop (default every 5s);
  - persisted paired receivers from `PairedReceiverStore`;
  - manually added endpoints (`host` or `host:port`; default port 8765);
  - health pings (`ReceiverProbe`) for paired/manual receivers not currently
    discovered.
  It exposes `StateFlow<List<CastDevice>>` with name, host:port, online/offline,
  paired state, source, protocol version, pairing requirement, and last-seen.
  Discovery snapshots mark devices online while present; paired receivers
  absent from broadcasts are periodically pinged and marked online/offline
  accordingly (reconnect logic). Manual entries are probed immediately on add
  and in each poll cycle.
- `CastDiscoveryViewModel` owns the controller (ViewModel scope), stores
  paired receivers and device identity (`DeviceIdentityStore` generates a
  stable `deviceId`, uses `Build.MANUFACTURER`/`MODEL` for `deviceName`), and
  exposes pairing/reconnect/forget methods.
- `DevicesScreen` (browser menu → **Cast devices**) provides:
  - permission card and automatic runtime request for nearby discovery;
  - Refresh, **Scan TV QR** (ZXing `ScanContract`, CAMERA permission), and
    **Add IP** manual dialog (host, port, optional pasted pairing code/QR
    text);
  - device cards with Online/Offline, Paired/Not paired, source badge, and
    actions: Pair via QR (unpaired), Reconnect and Forget (paired);
  - manual IP fallback and pairing-code paste when camera/QR is unavailable.

## Permissions

- Manifest: `NEARBY_WIFI_DEVICES` (API 33+, `neverForLocation`),
  `BLUETOOTH_SCAN` (`neverForLocation`) and `BLUETOOTH_CONNECT` (API 31–32),
  `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `CAMERA` (optional
  camera feature).
- `CastDiscoveryPermissions.requiredPermissions()` returns
  `NEARBY_WIFI_DEVICES` on Android 13+ and `BLUETOOTH_SCAN` +
  `BLUETOOTH_CONNECT` on Android 12 (API 31–32), none below 31.
  `DevicesScreen` requests the missing permissions on entry and exposes a
  Grant permission action if denied; discovery starts once permissions are
  available. Camera permission is requested by the ZXing capture activity when
  scanning a QR.

## Tests

- `:core:cast`: `PairingTest` (payload URI/JSON round-trip and validation,
  ticket single-use/expiry, persistence hooks, token rotation/revocation,
  HTTP pairing + device-token Cast session + `/api/v1/ping` probe, disabled
  pairing/unknown ticket errors) and `UdpDiscoveryTest` (responder ↔ client
  announce, advertised host/pairing flag, malformed packet tolerance, empty
  timeout).

## Emulator and manual-address testing

Two stock Android emulators cannot reach each other's `10.0.2.15` NAT address directly.
Run the TV app on a TV AVD and the phone app on a phone AVD, then bridge the TV control
port through the host:

```bash
adb -s <tv-emulator> forward tcp:8765 tcp:8765
curl http://127.0.0.1:8765/api/v1/ping
```

In the phone emulator: **Cast devices → Add IP**, host `10.0.2.2`, port `8765`, and
paste the current pairing token shown on the TV screen. The QR payload from an
emulator advertises `10.0.2.15`, which is not reachable from another emulator or a
real phone, so use the manual address override.

Manual pairing rules (`PairingPayload.resolve`):

- Full `wvc-pair://...` QR text without host override: uses the payload's host/port.
- Full QR text with host/port fields filled: the entered host/port override the scanned
  payload (useful when the TV picked the wrong network interface or is an emulator).
- Raw pairing token + host/port: constructs a payload from the TV screen's
  **Address** and **Pairing code** lines.
- The pairing ticket expires after 5 minutes; press **New code** on TV if needed.

QR scanning on an emulator requires the ZXing camera preview: use the emulator
Extended Controls → Camera (`Webcam0` pointed at a QR on another screen, or
`VirtualScene` with a QR image placed in view). Manual code entry is more reliable
and exercises the same `PairingClient` claim path.
