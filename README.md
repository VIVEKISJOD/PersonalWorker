# PersonalWorker (Phase 1 + 2A)

Every player gets one personal worker (a Citizens NPC) that really walks, mines and delivers.

## Needs
- Paper 26.3 server, Java 25
- Citizens (free): https://ci.citizensnpcs.co/job/Citizens2/ (use a build for 26.3)

## Install
1. Put `Citizens` and `PersonalWorker-0.1.0.jar` in the server's `plugins` folder.
2. Restart the server. `/plugins` should show both in green.
3. `/worker create`, then hold the Worker Control Laptop and right-click.

## Built in Phase 1
Worker per player, laptop + menus, /worker commands, dock + dock chest, 27-slot saved backpack,
follow / stay / home / come, respawn, task queue (pause, resume, cancel, reorder, urgent),
collecting wood, stone, coal, raw iron/copper/gold, redstone, lapis, diamond, emerald, dirt,
tool choice + durability, delivery to the dock chest, protection-plugin check, XP/levels,
simple lag slow-down, simple sentence understanding (`/worker say ...`), admin commands, saving.

## Not built yet
Smelting and crafting, farming, building, combat, working while the owner is offline,
friends/permissions sharing, free AI chat, digging tunnels to buried ores, skin list (use `/worker skin <name>`).

## If the build or server fails
Send the red error text (GitHub: Actions > failed run > red step, or the server console).
- "Unsupported api version": in plugin.yml change `api-version: '26.3'` to `'26.1'`.

## Added in Phase 2A
- `/worker make <item> <amount>` (also "collect 64 iron ingots"): plans real steps - mines raw materials,
  smelts in a furnace near the dock, crafts at a crafting table near the dock. Needs a crafting table /
  empty furnace within `crafting.station-radius` (16) blocks of the dock. Crafts that fit 2x2 need no table.
- Exploring: if nothing is found nearby the worker walks on (up to `explore.max-distance`, default 300) and looks again.
- Chunk tickets: a worker far from you keeps its surrounding chunks loaded (hard limit `chunks.max-total`).
- Lag limiter is OFF by default (`performance.mode: normal`). Set `auto` to turn it on.

## Still not built (Phase 2B and later)
Farming, combat modes, working while you are offline, building, free AI chat, friends,
digging tunnels to buried ores, taking ingredients out of the dock chest.
If the server stops while a furnace is smelting, the items stay in that furnace (take them out yourself).
