# MusicAssistant Binding

This binding integrates with [Music Assistant](https://music-assistant.io/), an open-source music server that manages players and music libraries.
Music Assistant can control various music players (Sonos, Chromecast, Squeezebox, etc.) and stream music from multiple sources.

## Supported Things

- `server` (Bridge): Represents a Music Assistant server instance.
  Communicates via the Music Assistant WebSocket API.
- `player`: Represents a single player managed by Music Assistant.
  Each player is discovered automatically from the connected server.

## Discovery

Music Assistant servers are automatically discovered on the local network using mDNS (service type `_mass._tcp.local.`).
Once a server bridge is configured, its players are periodically discovered and appear as player things.
The player ID is automatically populated during discovery.

The inbox lists the players the Music Assistant UI shows for playback: enabled and not hidden, including ones that are offline for now.
Players that only exist for a web browser or app client, and devices that do not play audio (displays, lights, remotes), are left out.
A player leaves the inbox when Music Assistant removes, disables or hides it, or when Music Assistant has not listed it for 10 minutes.
A player that is only offline stays, so an ignored inbox entry stays ignored.
Any player can still be added manually by its player ID.

When Music Assistant merges two players into one, a thing set up with the old player ID keeps working.
Its `playerId` property shows the ID Music Assistant uses now.

## Binding Configuration

This binding has no global configuration.

## Thing Configuration

### `server` Bridge Configuration

| Name        | Type    | Description                                                                        | Default                    | Required |
|-------------|---------|------------------------------------------------------------------------------------|----------------------------|----------|
| hostname    | text    | Hostname or IP address of the Music Assistant server                               | N/A                        | yes      |
| port        | integer | Port of the Music Assistant server                                                 | 8095                       | no       |
| token       | text    | Long-lived access token generated in Music Assistant settings                      | N/A                        | yes      |
| callbackUrl | text    | Base URL Music Assistant should use to fetch openHAB-served announcement audio     | Auto-detected and prefilled | no      |
| preAnnounce | boolean | Whether Music Assistant should play its pre-announcement attention sound first     | false                      | no       |

To generate a long-lived access token, open Music Assistant, go to Settings, then Users, select your user, open Tokens, and create a new token.

`callbackUrl` is mainly for systems where openHAB is reachable on more than one network address. By default,
the binding auto-detects an HTTP base URL and pre-populates that value in the bridge configuration so you can
see exactly what will be used for announcement playback. If Music Assistant reaches openHAB through a different
interface, hostname, reverse proxy, or subnet than the auto-detected one, override `callbackUrl` with the
correct externally reachable base URL. Any trailing `/` is ignored by the binding to avoid malformed
announcement URLs.

`preAnnounce` maps to Music Assistant's `pre_announce` flag for `players/cmd/play_announcement`. Enable it if
you want Music Assistant to play its short attention chime before spoken announcements such as text-to-speech.

### `player` Thing Configuration

| Name     | Type | Description                                               | Default | Required |
|----------|------|-----------------------------------------------------------|---------|----------|
| playerId | text | Player ID as assigned by Music Assistant (auto-populated) | N/A     | yes      |

## Channels

### Bridge (`server`) Channels

| Channel     | Type   | Read/Write | Description                                  |
|-------------|--------|------------|----------------------------------------------|
| status      | String | R          | Current status of the Music Assistant server |
| version     | String | R          | Version of the Music Assistant server        |
| playerCount | Number | R          | Number of players managed by this server     |
| apiRequest  | String | W          | Send an arbitrary raw JSON command to the Music Assistant WebSocket API (e.g. `{"command": "players/all"}`). A `message_id` is generated automatically if omitted. |
| apiResponse | String | R          | Raw JSON response for a command previously sent via `apiRequest`. Only responses to commands sent through that channel are posted here. If a request can't be sent at all (not connected, invalid JSON), a synthesized error response (`"error_code": -1`) correlated to the request's `message_id` is posted immediately instead of waiting for a reply that will never come. |

### Player Channels

| Channel       | Type        | Read/Write | Description                                        |
|---------------|-------------|------------|----------------------------------------------------|
| power         | Switch      | RW         | Power state of the player                          |
| volume        | Dimmer      | RW         | Volume level (0-100%). INCREASE/DECREASE change it by the player's volume step in Music Assistant. |
| mute          | Switch      | RW         | Mute state                                         |
| control       | Player      | W          | Playback control (play/pause/next/previous)        |
| stop          | Switch      | W          | Fully stops playback and releases the stream (send ON to trigger) |
| state         | String      | R          | Playback state (idle/paused/playing)               |
| currentTitle  | String      | R          | Title of the currently playing track               |
| currentArtist | String      | R          | Artist of the currently playing track              |
| currentAlbum  | String      | R          | Album of the currently playing track               |
| currentImage  | String      | R          | URL of the artwork for the currently playing track |
| albumArt      | Image       | R          | Album artwork image, fetched from currentImage URL |
| duration      | Number:Time | R          | Duration of the currently playing track            |
| elapsed       | Number:Time | R          | Elapsed playback time of the current track         |
| seek          | Number:Time | W          | Seek to a position (in seconds) in the current track |
| shuffle       | Switch      | RW         | Shuffle playback mode                              |
| repeat        | String      | RW         | Repeat mode (off/one/all)                          |
| nextTrackTitle    | String  | R          | Title of the next track in the queue               |
| nextTrackArtist   | String  | R          | Artist of the next track in the queue              |
| nextTrackAlbum    | String  | R          | Album of the next track in the queue               |
| previousTrackTitle  | String | R        | Title of the track that played immediately before the current one |
| previousTrackArtist | String | R        | Artist of the track that played immediately before the current one |
| previousTrackAlbum  | String | R        | Album of the track that played immediately before the current one |
| playlist      | String      | W          | Play a playlist by name (searched against your library) or by URI. Offers a dynamic dropdown of your library playlists in the UI, in addition to accepting free text. |
| groupLeader   | String      | RW         | Player this player plays along with; the player itself while it plays on its own. Offers a dropdown of the players it can join. |
| groupMembers  | String      | RW         | Comma-separated IDs of the players grouped to this player. Send a list of player IDs to set the group. |

`control` and `stop` are not interchangeable transport controls. `control`'s pause keeps the audio
stream open for an instant resume from the same position. `stop` fully tears down the stream (queue
position resets, buffers are released), letting the player - e.g. an AirPlay device - revert to
whatever it was doing before Music Assistant took it over. Use `stop` for "release this player"
automations (leaving home, end of day, etc.), and `control`'s pause/play for normal transport control.

### Grouping

Players play in sync when grouped, as in the Music Assistant UI.
Select a player in `groupLeader` to join it, and select the player itself to leave the group it joined; a leader that selects itself keeps its group.
From the leader's side, send `groupMembers` the full list of player IDs the group should have; an empty list ungroups them all.
For a group player created in Music Assistant, `groupMembers` holds its members, and `groupLeader` is always the group player itself.
Both channels show what Music Assistant reports, so a change shows once Music Assistant has made it.

Playing something on a grouped player, with `playlist` or `playMedia`, follows the player's settings in Music Assistant: by default the player leaves the group to play it on its own.

## Actions

Player things have actions to browse and search Music Assistant and play what they find.

| Action                                                  | Returns                  | Description |
|---------------------------------------------------------|--------------------------|-------------|
| `browse(path, limit, offset)`                           | `items`                  | Lists a folder. An empty path lists the top level. `limit` and `offset` page through large folders; the `..` entry counts as one of the items. |
| `search(query, mediaTypes, limit, providers, playable)` | `items`                  | Searches the library and music providers. `mediaTypes` is a comma-separated list of the `type` values to return, such as `track,album`; empty searches all. `limit` applies per media type. `providers` limits the search to providers such as `spotify` or `pandora`, or `library` for Music Assistant's own library; empty searches all. `playable` set to `true` leaves out entries that are not `playable`. |
| `playMedia(uri, option)`                                | `true` if MA accepted it | Plays an item on the player. `option` is `play`, `replace`, `next`, `replace_next` or `add`; empty uses the default for the media type. |

`browse(path)`, `search(query)`, `search(query, mediaTypes, limit)`, `search(query, mediaTypes, limit, providers)` and `playMedia(uri)` are shorter forms for scripts.

The actions wait for Music Assistant's answer, so the rule that calls them waits too: up to 30 seconds for `browse` and `search`, and for `playMedia` until playback starts, up to 60 seconds.
If `playMedia` runs out of time it returns `false`, even though Music Assistant may still start playing.
When a call fails, for example while the server is offline, `items` is empty and `playMedia` returns `false`; the log says why.

Music Assistant servers before 2.10 search every provider, and servers before 2.11 list whole folders.
For those the binding applies `providers`, `limit` and `offset` to what the server returns.

Each entry in `items` has:

| Field      | Description |
|------------|-------------|
| `name`     | Display name. |
| `type`     | Media type, such as `folder`, `artist`, `album`, `track`, `playlist` or `radio`. |
| `uri`      | Pass to `playMedia`. |
| `path`     | Folders only. Pass to `browse` to list the folder. The `..` entry leads back up. |
| `playable` | Whether `playMedia` can play it: Music Assistant can play it, and a provider Music Assistant has loaded has it available. Most folders can't be played, but some can, such as a provider's new releases. |
| `image`    | Artwork URL, if any. Images only Music Assistant can read come through its image proxy, at the base URL set in Music Assistant's web server settings. |
| `artist`   | Artists, for tracks and albums. |

The actions also work over the REST API.
`GET /rest/actions/<thingUID>` lists them with their UIDs, which end in a hash of the action's signature (`#` is `%23` in a URL):

```shell
curl -X POST -H "Authorization: Bearer <api token>" -H "Content-Type: application/json" \
  -d '{"path": ""}' \
  "http://openhab:8080/rest/actions/musicassistant:player:myserver:kitchen/musicassistant.browse%232b32f4ebce41d3bd03ece6cf697b7299"
```

In a JavaScript rule:

```javascript
const ma = actions.thingActions("musicassistant", "musicassistant:player:myserver:kitchen");
const playlist = ma.search("Morning Coffee", "playlist", 1).get("items")[0];
if (playlist) {
    ma.playMedia(playlist.get("uri"), "replace");
}
```

## Full Example

### Thing Configuration

```java
Bridge musicassistant:server:myserver "Music Assistant" [hostname="192.168.1.100", port=8095, token="your-long-lived-token", callbackUrl="http://192.168.1.50:8080", preAnnounce=true] {
    Thing player kitchen "Kitchen Speaker" [playerId="squeezelite_kitchen"]
    Thing player livingroom "Living Room" [playerId="sonos_living_room"]
}
```

### Item Configuration

```java
Switch KitchenSpeaker_Power { channel="musicassistant:player:myserver:kitchen:power" }
Dimmer KitchenSpeaker_Volume { channel="musicassistant:player:myserver:kitchen:volume" }
Switch KitchenSpeaker_Mute { channel="musicassistant:player:myserver:kitchen:mute" }
Player KitchenSpeaker_Control { channel="musicassistant:player:myserver:kitchen:control" }
String KitchenSpeaker_State { channel="musicassistant:player:myserver:kitchen:state" }
String KitchenSpeaker_Title { channel="musicassistant:player:myserver:kitchen:currentTitle" }
String KitchenSpeaker_Artist { channel="musicassistant:player:myserver:kitchen:currentArtist" }
String KitchenSpeaker_Album { channel="musicassistant:player:myserver:kitchen:currentAlbum" }
Switch KitchenSpeaker_Shuffle { channel="musicassistant:player:myserver:kitchen:shuffle" }
String KitchenSpeaker_Repeat { channel="musicassistant:player:myserver:kitchen:repeat" }
```
