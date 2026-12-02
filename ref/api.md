# Media server API notes

This document records the connection defaults and API contracts needed to connect Bell to Jellyfin, Emby, Subsonic-compatible servers, and Plex Media Server. Port numbers are defaults, not discovery guarantees. Users may put a reverse proxy, a URL path prefix, TLS termination, or custom ports in front of a server.

## Default ports

| Server | Client-facing endpoint | Default transport | Other local network ports |
| --- | --- | --- | --- |
| Jellyfin | HTTP `8096`, TCP | HTTPS `8920`, TCP, when enabled | `7359/UDP` client discovery. `1900/UDP` SSDP may also be used for local discovery. |
| Emby | HTTP `8096`, TCP | HTTPS `8920`, TCP, when enabled | `7359/UDP` server discovery. HTTP, HTTPS, and public router ports are configurable. |
| Subsonic | HTTP `4040`, TCP | HTTPS is optional and configured separately | HTTPS configuration differs by installation. Windows documents `443` as its default; the Linux configuration documents an example port of `4443`. A WAR installation inherits its servlet container's port and context path. |
| Plex Media Server | PMS `32400`, TCP | HTTPS depends on the selected server connection URI and certificate configuration | `32410`–`32414/UDP` current GDM discovery; `5353/UDP` older Bonjour/Avahi discovery; `1900/UDP` DLNA; `32469/TCP` DLNA; `8324/TCP` Plex Companion for Roku. |

For Plex remote access, the external TCP port may be chosen by the user, while the internal PMS port remains `32400/TCP`. Emby allows distinct public ports and forwards them to the configured local HTTP or HTTPS listener. A client should connect to the address and port supplied by the user or by that server's discovery mechanism. It should not assume that the public port is the same as the local port.

Sources: [Jellyfin network ports](https://jellyfin.org/docs/general/post-install/networking/), [Emby connectivity and port forwarding](https://www.emby.media/support/articles/Connectivity.html), [Subsonic installation](https://www.subsonic.org/pages/installation.jsp), [Subsonic network setup](https://plugin.subsonic.org/pages/getting-started.jsp), [Plex firewall ports](https://support.plex.tv/articles/201543147-what-network-ports-do-i-need-to-allow-through-my-firewall/), [Plex remote access](https://support.plex.tv/articles/200931138-troubleshooting-remote-access/).

## API roots and authentication

| Server | API shape | Authentication |
| --- | --- | --- |
| Jellyfin | JSON REST endpoints such as `/System/Info/Public`, `/Users/AuthenticateByName`, and `/Items` | Send a `MediaBrowser` authorization header on sign-in and authenticated requests. The resulting access token and user ID are associated with the server ID. |
| Emby | JSON REST endpoints such as `/System/Info`, `/Users/AuthenticateByName`, and `/Items`. An `/emby` path segment appears in some published examples and reverse-proxy setups. | Send an `Emby` authorization header with the client identity and device. Sign in with `POST /Users/AuthenticateByName`, then send the returned access token as `X-Emby-Token`. |
| Subsonic and compatible servers | REST-style calls of the form `/rest/{method}.view`. A servlet deployment can add a context prefix, for example `/subsonic/rest/`. | Use the username and an API-version-appropriate credential. API 1.13 and later recommends `t=md5(password + salt)` and `s={salt}`. Include `v`, `c`, and a response format such as `f=json` on every call. |
| Plex Media Server | PMS resources such as `/library/sections`, `/library/metadata/{ratingKey}`, and `/`; request JSON with `Accept: application/json`. | Native clients use Plex account PIN sign-in. Resolve the account token to server resources, then use each PMS resource's `accessToken` and connection URLs. Send `X-Plex-Token` and a stable `X-Plex-Client-Identifier`. |

The product name and authentication scheme distinguish Emby from Jellyfin even though many MediaBrowser routes and DTOs are compatible. Keep server identity and client credentials attached to the session so switching between servers never sends one server's token to another.

Sources: [Emby user authentication](https://dev.emby.media/doc/restapi/User-Authentication.html), [Emby API-key authentication](https://dev.emby.media/doc/restapi/API-Key-Authentication.html), [Subsonic REST API](https://subsonic.org/pages/api.jsp), [Plex Media Server API](https://developer.plex.tv/pms/).

## Music API mapping

### MediaBrowser

Use one shared HTTP implementation for the compatible catalog and account surface. `JellyfinDialect` and `EmbyDialect` identify the server and describe supported endpoints; the shared client applies the matching authorization scheme and token header. Preserve Jellyfin-specific SyncPlay, Quick Connect, and lyric extensions behind dialect capabilities rather than assuming that Emby provides them. Preserve user-supplied base paths when constructing endpoint URLs.

### Subsonic

Map protocol records into Bell's common `Item` and lyric models in the Subsonic adapter. Relevant calls include `getMusicFolders`, `getIndexes` or `getArtists`, `getAlbumList2`, `getAlbum`, `getSong`, `search3`, `getLyrics` (looked up by artist and title), `stream`, and `getCoverArt`. Bell stores the per-session Subsonic token as its random salt and MD5 digest pair; each request sends the API-required `u`, `t`, `s`, `v`, `c`, and `f=json` parameters. Subsonic lyrics returned as plain text map to untimed lyric lines. Playlist mutation and star/unstar calls should only be exposed where the authenticated user has permission. Preserve server IDs as stable source IDs rather than coercing them into Jellyfin endpoints.

Subsonic-compatible servers differ in optional methods and extensions. Check `/rest/ping.view` and retain the returned API error code. A successful TCP connection alone does not identify a compatible server.

### Plex

Plex sign-in uses the official PIN flow, then resolves the account token to available server resources and per-server access tokens. Prefer local connection URLs, then other direct URLs, and use a relay only as a fallback. Plex rating keys and `key` paths identify library objects. Resolve relative `key` values against the PMS base URL and attach the PMS-specific access token to the request. Map Music sections, artists, albums, and tracks from Plex's `MediaContainer` into common items. The Plex PMS API is commonly XML unless the client requests JSON explicitly.

## Code layout

```text
core/data/src/commonMain/kotlin/com/mocharealm/bell/data/network/
├── mediabrowser/
│   ├── MediaBrowserApi.kt
│   ├── MediaBrowserDialect.kt
│   ├── JellyfinDialect.kt
│   └── EmbyDialect.kt
├── subsonic/
│   ├── SubsonicApi.kt
│   ├── SubsonicModels.kt
│   └── SubsonicLyricsMapper.kt
└── plex/
    ├── PlexApi.kt
    └── PlexModels.kt
```

Keep transport and wire DTOs within each protocol package. `Session.protocol` records the server dialect alongside its token so a credential is never sent to another server family. The shared repository interfaces and common domain models remain the app-facing boundary. Model unsupported operations as explicit protocol capabilities so SyncPlay or account-management methods from one server are never sent to another server by accident.
