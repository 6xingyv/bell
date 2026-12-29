# BellCore for the native iOS app

See [the Apple project map and Release build sequence](README.md) for source placement and outputs.

The Gradle project under `ios/` is intentionally independent of Android, Desktop,
Compose, and Glasmio. `domain-logic` and `network-data` compile Bell's canonical
common sources in place. The pure playback queue editor is reused as-is.
`bell-core` is the only module exported to Swift. Dependencies are not
exported, so `Session`, repositories and credentials are not Swift API.

## Production build

Build the host through Xcode using its Bell scheme.
The first Xcode phase invokes `./gradlew :bell-core:embedSwiftExportForXcode`
in this directory. Kotlin 2.5.0 generates the Swift modules and static library
for the selected device/simulator and configuration. iOS 26 remains the deployment
target. The temporary CI recipe resolves Kotlin/Gradle/Xcode dependencies without
private evaluation inputs; decrypt the authorized evaluation input only for the
native archive step, remove it immediately afterwards, then invoke Xcode. Build
the Zig audio archive separately before linking the application;
do not link the old Objective-C BellCore framework alongside Swift export.

## Boundary

Import `BellCore` in the Swift host and own one `BellCoreClient(deviceName:)`
on the main actor. `restore` restores the Keychain account and persistent
catalog, downloads, and paused queue. `refreshLibrary` is the explicit network
refresh. Observe snapshots with `observeState`, or use `snapshot()` after a
completed mutation. Swift async calls and typed Flow subscriptions use Swift Task cancellation;
a cancelled operation propagates cancellation to the Kotlin coroutine. Cancellation before an
account credential write aborts it; once that short durable write has started,
a successful write always revokes the previous queue/transport lease and
publishes the matching account to observers, even if the request was cancelled.
Read the observer or the current snapshot before retrying authentication.
`restore` safely retries unfinished local catalog, download and queue recovery
without logging out, clearing a fresh catalog, or replacing a newer queue.
Optional local cache failures are snapshot warnings, not failed account restore.
The host must observe `identityRevision` to revoke the physical transport;
queue `generation` also changes for normal track selection and is not an
account identity. A failed operation throws BellRequestError with a stable failure code and optional HTTP status; localize those in
Swift. Do not log passwords, transport arguments, or NSURLRequest descriptions.

`BellPlaybackLoad` is a one-use player handoff. A local indexed download can be
opened as an on-disk file, while Jellyfin/Emby resolve to a token-free URL and a
single authentication header for the native audio source. Validate same-origin
at the audio transport too, never forward credentials on redirects, and apply
the load only to its matching generation. Swift owns AVAudioSession and media
presentation; C/Zig owns real-time rendering. Only playback commands, progress,
metadata and (out-of-band) cover images cross the bridge. Call `reportPlayback`
on actual engine state; BellCore applies the active report/durable-save clocks.
Call `savePlaybackCheckpoint` before backgrounding. There is no timer while
paused. Device/UI actions may not infer successful engine playback from a
successful queue selection. For a remote seek, call
`seekSelection(positionMs:generation:)` on the current generation
to obtain a new one-use ticket. Do not retain a credential for later seeks.
Before opening or reopening, BellCore saves only the previous observed
checkpoint. The new ticket's target is intent, not position. Lifecycle,
sign-out and queue edits cannot overwrite that checkpoint until the ticket is
consumed and the matching native transport reports genuinely playing. Do not
report a speculative paused, loading, failed, or synthetic playing value.
A seek held paused preserves the previous durable position until playback
resumes. Call `reportPlayback` with actual positions from the current source
only; the Swift source callback must fence replacements that share a queue
generation.

## Feature coverage and limits

- Jellyfin/Emby use their real MediaBrowser repositories. Plex uses the real
  PIN flow and the approved account's resource catalog, with explicit server
  selection; only the browser approval URL is exported, never the app token.
  A saved-account chooser and server/address management use the actual Keychain
  and account repositories. Subsonic uses its stock wire token from Apple
  CommonCrypto, not a fictional authentication header.
- Call `withTransportV2` for direct four-protocol playback. Plex uses
  X-Plex-Token; Subsonic u/s/t need the designated native auth entry point, not
  a credential query retained or logged by Swift. A stock server that ignores
  Range does not yet have a validated sequential/random-seek route.
- Real persisted account-scoped catalog and downloaded track files, queues and
  positions, catalog refresh/Search/detail/artwork, line-level lyrics,
  favorites/playlists, and a small set of iOS presentation settings are exposed.
  D overlay storage owns the Keychain-scoped local catalog, resumable transfer
  journal, artwork/lyric cache and offline collection index. Files app imports
  copy only the explicitly selected URL, and local-import IDs cannot be sent
  to server reports, playlist edits, lyrics, remote control or SyncPlay.
  Swift reports actual network-path conditions; downloads respect the
  configured metered policy even if a path changes between chunks.
- Scope-bound remote discovery and protocol commands use the real four
  adapters. Jellyfin/Emby are filtered to the signed-in user before export;
  Plex Companion and Subsonic Jukebox keep their stock shared-output model.
  Explicitly selected but disconnected outputs do not fall through to local
  playback. iOS foreground or a selected remote output may need refresh;
  an unselected background client does not poll.
- SyncPlay reuses canonical Jellyfin listening timing and queue/command
  mapping. Swift observes native intents, fences by identity and instruction
  ID, waits for actual native preparation where applicable, and acknowledges
  the matching ticket. Local transport must not bypass an active group or
  selected remote output. Proprietary Bell move/follow/overlap needs its
  separate proof exchange; the stock command lane does not spoof that proof.
  Swift must recheck isNativePlaybackIntentCurrent after each suspension and
  heed a matching Revoke. MEDIA_READY is sufficient for a paused group
  pre-roll acknowledgment only on the exact current C revision; it is not
  durable seek or presentation evidence. Native seekability must be reported
  per source; forward-only 200 and unknown transports cannot reopen at a
  random position.
- Native HTTP audio is owned by the C/Swift retained-source transport; URL
  issuance is not proof of runtime transport availability. Native readiness,
  non-range capability, transcode/Wi-Fi policy and advanced audio and TTML
  are separate integration gates. Call
  `reportNativePlayback(generation:transportRevision:positionMs:paused:ended:)`
  with the transport revision delivered by that load to reject late samples
  from an earlier same-generation seek. Only genuine native playing from an
  acknowledged current presentation may advance a proposed position.
- The checkout used to prepare this source did not have xcross, the repository
  Gradle wrapper JAR, or an Apple SDK. No native build, device run, or test
  was performed here. Verify the generated `BellCore.h` (especially callback
  boxing), framework linking, and the native server/audio route during the
  authorized build on the configured host.


### Confirmed queue modes, history and continuation

The host calls `advanceAfterTrack(generation:completion:)` only after reporting a
verified EOF for the same current generation. Explicit Next is distinct from
automatic EOF (repeat-one only affects the latter). Shuffle and repeat reuse the
same pure queue policy as Android/Desktop. Queue changes distinguish manual and
suggested items. Durable history records the prior audible occurrence only when
the new occurrence is presented; neither an abandoned load nor a paused seek
advances the committed position. Autoplay and stations use the active account's
canonical catalog mix near the end of the played queue, with a single in-flight
request and no polling when paused. Starting a station from the current item
changes upcoming items, not the native playback position. Such changes (or a
SyncPlay/remote command) may return a successful nil ticket.

Local playback resolves its sandbox file while protecting the admission from
download removal. Consumed native file leases stay protected until a newer
source is actually confirmed or a native Stop/account change revokes them.
Canceling the underlying download through the facade completes an independent,
still-live request with `DownloadCancelled`; canceling the observer request
itself remains cancellation.


### Native successor reservations and rendered authority

The Swift host opts into `setNativeTransitionsAvailable` only after wiring the
serialized native withdrawal and presented-transition paths. The current item,
next exact occurrence, account revision and transport generation must all match
the reservation. Early AutoMix uses the canonical server track analysis and
unchanged lead window; absence of useful analysis uses ordinary crossfade (or
canonical same-track repeat) instead of advertising an invented musical plan.
Crossfade and the gapless no-overlap path use the same typed direct/local source
ports. No entire-track preparation is downloaded by the facade. A remote plan
with a nonzero incoming cue requires the range-capable typed transport.

For a planned-source mutation, the host receives a withdrawal event. Discard
only a positively withdrawn, never submitted, or terminally failed native
preparation; a false cancel is not a transition acknowledgement. Confirm only
with the actual matching C11 rendered transition ID, outgoing transport
revision, new native graph generation and presented sample position. A real
first sample may be at 0 ms. Native prepared admission and MEDIA_READY are not
rendered output. Once prepared output is presented, the facade atomically moves
the exact occurrence, returns its new KMP generation/revision and checkpoints
its real position. A matching confirmed SyncPlay EOF instead promises one
server-owned Next command; the native host must not advance the local queue.

Sound-file leases surviving account replacement remain protected until Swift
confirms the previous identity's native transport was actually stopped.
Similarly, release a failed source's retained file leases only on actual native
stop; release does not overwrite the old confirmed queue position.


### Explicit Jellyfin handoff

The Swift device selector distinguishes selecting a remote controller from moving
the actual listening output. `transferListeningOutput` accepts only a reachable
same-user Jellyfin Bell recipient supporting the canonical command, and only
pauses local audio after the target reports the matching receipt, occurrence ID,
and advancing position. A null device returns a prior local-origin receipt only
when its exact current remote queue occurrence can be read; native playback on
this device must be confirmed before asking the other device to restore. The
recipient checks the server's outer ControllingUserId, not custom command
arguments. The private exchange supports acting as source, destination, third
controller, and explicit observed-source takeover on this device. Both peers
must negotiate the original occurrence and receipt. The source challenges its
destination (matching body and nonce), checks the destination's fresh played
state, quiesces any overlapping local transition and confirms native Pause
before advertising Committed. An uncertain Commit never triggers a broad Stop.
The independent remote overlap clock relay is a separate contract and is not
claimed here. The iOS capability is disabled until Swift installs its actual
native directive observer. Neither HTTP acknowledgement nor app suspension is
evidence of audio, and no release verification is implied.


### Paused seek position evidence

An explicit same-occurrence seek may persist a new silent position only when
the host presents the exact C12b native revision/generation/request proof and a
positive decoded-media timestamp measurement (zero is a valid real position).
The bridge stores the measured PTS in milliseconds, not the requested value,
rejects far forward snaps, and does not report a new play start. Missing/unknown
PTS, MEDIA_READY, unrelated initial loads, and parked provisional positions
remain uncommitted. A local in-place seek is fenced by a one-use KMP revision
admission; a canceled/unconsumed ticket does not invalidate its still-playing
source, and only a definitive native rejection with that source retained may
restore the previous reporting revision.
