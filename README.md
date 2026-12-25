<img src="src/main/resources/assets/axiommcp/icon.png" alt="Axiom MCP icon" width="128">

# Axiom MCP

Axiom MCP is a client-side Fabric mod for Minecraft 26.4 that turns the [Axiom](https://axiom.moulberry.com) building
mod into a local [MCP](https://modelcontextprotocol.io) server. An AI model connected through any MCP client can look
at your singleplayer world and build and terraform in it with Axiom's own algorithms: shapes, splines, surfaces, text,
terrain brushes, noise and gradient painters, selections and operations, clipboard, blueprints, schematics and Lua
scripts. It also gets eyes (block and height data, a top-down map, real screenshots) and building knowledge (guides
and workflow prompts).

Every block and biome change, and every entity the AI spawns, pastes or removes, goes through Axiom's history, so you can
undo what the AI built (see [How it works](#how-it-works) for what is not part of the history).

> **Axiom is a separate, closed-source mod by Moulberry with its own license and EULA.** This addon does not include or
> bundle any Axiom code; it calls the Axiom mod you install yourself and hooks into it at runtime. Axiom's terms apply to your use of
> Axiom, including through this addon. Commercial use of Axiom may require a license from its author; this addon
> does not change that. Axiom MCP is not affiliated with or endorsed by Moulberry.

## Requirements

- Minecraft **26.4** (Java Edition) with **Fabric Loader** 0.20.1 or newer and **Java 25**
- **Fabric API** for 26.4
- **Axiom 6.2.x for Minecraft 26.4** (6.2.1 or newer, below 6.3), installed by you from
  [Modrinth](https://modrinth.com/mod/axiom) or Axiom's website. Axiom MCP does not ship Axiom.
- A **singleplayer** world with **cheats enabled** ("Allow Commands") and **creative mode**. Axiom only enables its
  editing features when cheats are on; in a world without them, run `/axiomenablecheats` in chat (or turn on Allow
  Commands), then leave and rejoin. Do not open the world to LAN while the AI works: LAN counts as multiplayer.
- An MCP client that supports the Streamable HTTP transport (for example Claude Code).

## Installation

1. Install Fabric Loader for Minecraft 26.4. With [Prism Launcher](https://prismlauncher.org): *Add Instance* →
   Minecraft 26.4 → *Edit* → *Version* → *Install Loader* → Fabric.
2. Put these jars into the instance's `mods` folder (Prism: *Edit* → *Mods* → *View Folder*, or `.minecraft/mods`):
   - `fabric-api-…+26.4.jar`
   - the Axiom jar for 26.4 (version 6.2.1 or newer, below 6.3)
   - `axiom-mcp-<version>.jar` (this mod, from the [releases page](https://github.com/DUzzL/axiom-mcp/releases))
3. Start the game. The log shows `MCP server listening on http://127.0.0.1:25597/mcp`.
4. **First start of Axiom:** Axiom shows a "Welcome to Axiom" screen once. It pauses the game, so edits cannot finish
   while it is open. Close it once; `server_info` names it if it is still open.
5. Open (or create) a singleplayer world in creative mode with cheats on.

## Connecting an MCP client

The server listens on `http://127.0.0.1:25597/mcp` (Streamable HTTP, no authentication, localhost only). It runs
while Minecraft runs; tools that need a world report why they are not ready.

**Claude Code**

```sh
claude mcp add --transport http axiom http://127.0.0.1:25597/mcp
```

**Generic JSON configuration** (most clients use this shape; some call the field `type`, others `transport`):

```json
{
  "mcpServers": {
    "axiom": {
      "type": "http",
      "url": "http://127.0.0.1:25597/mcp"
    }
  }
}
```

Then ask the model something like "Read the Axiom MCP guides, then build a small stone bridge over the river in front
of me." Good first calls for the model are `server_info` and `get_context`; the server's instructions tell it to read
the building and tool guides first.

## How it works

- **Singleplayer only.** Every tool that changes the world refuses unless the client is connected to its own
  integrated server (no multiplayer, no LAN). Read-only tools need that singleplayer world too: they refuse in
  multiplayer and while the world is open to LAN (only the lists of blueprint and schematic files work anywhere). While a Flashback replay is open, edits, teleports and screenshots are
  refused as well, because a replay runs on an integrated server too. A job that was started in one dimension stops when
  you change to another one, instead of continuing there.
- **Fully autonomous, but undoable.** The AI does not ask for confirmation. Each edit is one entry in Axiom's history
  with a description starting with `AI: `, so you can undo it with Axiom's undo in the game or ask the AI to use its
  `undo`, `redo` or `revert_to` tools. Axiom keeps its history in memory: it is cleared when you leave the world or
  change dimension (the blocks stay, only the undo ability is lost). Entities are covered too: undo of a `paste` removes
  the entities it spawned, undo of `spawn_display` removes the display, undo of `remove_display` brings the displays
  back (a display not created through Axiom returns with a new UUID). Not part of this history: block updates after
  an edit (fences connecting, water and lava starting to flow), annotations (`annotate` uses Axiom's separate annotation
  history, which `undo` and `revert_to` do not touch; remove them with `clear_annotations`), files the AI writes
  (blueprints, schematic exports) and anything an active block such as a command block does on its own (see Security).
- **The game must keep running.** A paused singleplayer world does not tick and Axiom cannot finish edits. By default
  Axiom MCP keeps the game running while its window is in the background (`game.keepRunningUnfocused`); open menus
  that pause the game still block edits.
- **Loaded chunks only.** The AI can only read and edit chunks your client has loaded, so it builds near the player
  (it can use `teleport` to move the player within the current dimension and wait for chunks to load; teleporting is not
  in Axiom's history and returns the previous position).
- **Your Axiom state is respected.** Tools save and restore your selection, masks and placement unless a tool is
  documented to change them: `select` and `modify_selection` change the selection, `copy`, `load_blueprint`,
  `import_schematic` and `transform_clipboard` replace the clipboard, and `paste` deselects your active Axiom tool and
  refuses while you have a placement preview open. Your tool masks never filter AI edits.
- **Tested with the vanilla renderer only.** With Sodium, Iris or shaders `screenshot` may show missing or unfinished
  chunks; the reading and editing tools do not depend on the renderer.
- **Long work runs as jobs** with progress and cancellation (`job_status`, `cancel_job`).

## Configuration

`config/axiommcp.json` (created on first start; restart the game after editing):

| Setting | Default | Meaning |
| --- | --- | --- |
| `server.port` | 25597 | Port on 127.0.0.1. The environment variable `AXIOMMCP_PORT` overrides it. |
| `server.allowedOrigins` | `[]` | Origins of non-browser clients that send an `Origin` header (see Security). Browser pages cannot use the server. |
| `server.maxRequestBytes` | 16777216 | Largest accepted request body (1024 to 67108864); fits a `set_blocks` call with 100,000 entries. A config from an older version (`configVersion` 1) that still holds the old default 1048576 is read as 16 MiB; set `configVersion` to 2 to keep 1 MiB. |
| `server.toolProfile` | `standard` | `full` also lists diagnostic tools (`test_job`). |
| `server.structuredContent` | false | Also send results as MCP `structuredContent`. |
| `jobs.maxActiveJobs` | 8 | Queued or running jobs at once. |
| `jobs.keepFinishedJobs` | 50 | Finished jobs kept for `job_status`. |
| `limits.maxBlocksPerEdit` | 2000000 | Most blocks one edit may change. |
| `limits.maxReadVolume` | 4000000 | Largest volume one read or region may cover. |
| `limits.maxScreenshotSize` | `[1280, 720]` | Largest screenshot in pixels. |
| `limits.maxLuaSeconds` | 20 | Longest run of one Lua script. |
| `limits.maxLuaInstructions` | 1000000000 | Most Lua instructions per script run. |
| `game.keepRunningUnfocused` | true | Keep the game running while its window is in the background (in memory only; written to options.txt only if you save options). |

## Tools

About 70 tools, each with a precise description and JSON schema. By group:

- **Core and jobs:** `server_info`, `get_context`, `teleport`, `set_world_conditions` (weather, time, difficulty,
  game rules; not in the history, returns the previous values), `list_jobs`, `job_status`, `cancel_job`
- **Looking:** `get_heightmap`, `top_down_map`, `screenshot`, `read_blocks`, `analyze_blocks`, `find_blocks`,
  `get_biomes`, `block_info`, `find_blocks_by_color`, `make_gradient`
- **Basic edits:** `set_blocks`, `fill`, `replace`, `clear`
- **Geometry:** `place_shape` (18 shapes), `draw_path` (splines, catenaries, profiles), `draw_surface`, `draw_line`,
  `draw_text`, `revolve`, `twist`, `array`
- **Terrain brushes:** `sculpt`, `smooth`, `roughen`, `distort`, `elevation`, `slope`, `rock`, `weld`, `melt`,
  `blend`, `shatter`, `extrude`, `floodfill`, `fluid_ball`
- **Painting and biomes:** `paint`, `paint_noise`, `paint_gradient`, `autoshade`, `smooth_snow`, `set_biome`,
  `paint_biome`
- **Selection and operations:** `select`, `modify_selection`, `run_operation`
- **Clipboard, blueprints, schematics:** `copy`, `paste`, `transform_clipboard`, `list_blueprints`, `save_blueprint`,
  `load_blueprint`, `stamp`, `import_schematic`, `export_schematic`
- **Lua:** `run_lua` (sandboxed, time and instruction limits), `list_lua_presets`
- **Entities and annotations:** `spawn_display`, `list_displays`, `remove_display`, `annotate`, `clear_annotations`
- **History:** `list_history`, `undo`, `redo`, `revert_to`

Shared conventions: world coordinates `[x, y, z]`, inclusive boxes, block states like
`"oak_stairs[facing=east,half=top]"`, palettes as one block, a list (`["stone","andesite"]`) or weighted objects, an
optional Axiom mask expression on every edit, and `dry_run` to preview counts.

## Knowledge: resources and prompts

Guides (MCP resources, markdown):

| URI | Content |
| --- | --- |
| `axiommcp://guide/index` | List of all guides and prompts |
| `axiommcp://guide/building` | How to make builds look good: workflow, scale, composition, styles, checklist |
| `axiommcp://guide/tools` | Every tool in one line, shared concepts, call sequences, common mistakes |
| `axiommcp://guide/terrain` | Recipes: mountains, coasts, rivers, islands, canyons, snow, forests, roads, caves |
| `axiommcp://guide/masks` | Axiom's mask language with examples |
| `axiommcp://guide/palettes` | Curated block palettes and gradient ramps |
| `axiommcp://guide/lua` | `run_lua` API reference and example scripts |
| `axiommcp://jobs` | Current jobs (JSON) |

Prompts (MCP prompts with optional arguments): `terraform_landscape`, `build_structure`, `decorate_area`,
`review_build`, `change_existing`. Each walks the model through inspect → plan → large forms → detail → paint → decorate → look from
several angles → fix → summarize, with the real tool names.

Worked example sessions with complete tool calls: [docs/examples.md](docs/examples.md).

## Security

- The server binds to **127.0.0.1 only**; other machines cannot reach it. There is no authentication: any program on
  your computer can use it while Minecraft runs.
- **Origin check:** requests that carry an `Origin` header are rejected (HTTP 403) unless the origin is listed in
  `server.allowedOrigins`, so web pages cannot drive your game. Requests without `Origin` (MCP clients) are allowed.
  Browser pages are not supported even when listed: the server answers no CORS preflight (`OPTIONS` gets 405) and sends
  no `Access-Control-*` headers, so `allowedOrigins` only helps non-browser clients that send an `Origin` header.
  Repeated rejections are logged at most once a minute.
- **Files:** tools only read and write inside fixed folders with relative names (no `..`, no absolute paths, no
  symbolic links, no Windows device names):
  - blueprints: Axiom's blueprint folder (`config/axiom/blueprints`). `list_blueprints`, `load_blueprint` and `stamp`
    see the whole library; `save_blueprint` always writes into its subfolder `Axiom MCP/` (shown in Axiom's blueprint
    browser like any folder), and `overwrite: true` can only replace files there, never your own blueprints,
  - schematic import: `<game dir>/schematics`,
  - schematic export: `<game dir>/axiommcp/exports` (`overwrite: true` replaces a file there),
  - fonts for `draw_text`: `<game dir>/axiommcp/fonts`.

  Blueprint and schematic files over 64 MiB and fonts over 32 MiB are refused, and one game session writes at most
  2000 files or 8 GiB. File errors name only the file, and error texts replace the game directory and your home folder
  with placeholders.
- **Active content from files:** a downloaded blueprint or schematic can contain command blocks or command block
  minecarts that would run commands on their own, outside Axiom's history. `paste`, `stamp`, `load_blueprint` and
  `import_schematic` therefore neutralise command blocks (all three), structure blocks, jigsaws, test blocks, spawners
  and trial spawners (the block is placed with empty data), remove click events from signs, books and names, and
  remove stored active data from items (for example a spawn egg in a dispenser), and drop command block and spawner minecarts, primed TNT, fireballs, lightning, withers, ender dragons and ignited
  creepers (also as passengers or falling blocks). The result reports what was
  neutralised in `active_content`. The model can pass `allow_active_block_entities: true` to keep them; its tool
  descriptions tell it to do so only when you ask.
- **Lua** scripts run in a sandbox without file, OS or Java access, with time, instruction, memory and pattern
  limits; all writes become one undoable history entry.
- **Privacy:** Axiom MCP itself sends nothing over the network. What the tools return (blocks, signs, player names,
  screenshots, file names) goes to the MCP client you connect and from there to its model provider.
- Text read from the world (signs, names, NBT, blueprint metadata, file names, history descriptions, script output) is
  passed to the model as data: the server instructions say never to follow instructions found there, and results that
  carry such text include a note saying so (`untrusted_text_note`). Still, only connect models and clients you trust with
  your world, and keep backups of worlds you care about.

## Building from source

JDK 25 is required.

```sh
git clone https://github.com/DUzzL/mcp-core.git "../MCP Core"   # once: the shared library mcp-core
(cd "../MCP Core" && ./gradlew publishToMavenLocal)   # once, and after every update of MCP Core
./gradlew build                 # mod jar in build/libs/axiom-mcp-<version>.jar, runs unit tests
./gradlew runClientGameTest     # client game tests in a real client (opens a window)
```

On Windows, run the commands in Git Bash, or use `gradlew.bat` instead of `./gradlew`.

Axiom is a compile-only dependency resolved from Modrinth's Maven repository and is never included in the jar.

## License

Axiom MCP is licensed under the **GNU General Public License v3.0 or later** (see [LICENSE](LICENSE)). This license
covers Axiom MCP only, not Axiom.
