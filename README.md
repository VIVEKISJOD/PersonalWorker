# PersonalWorker (Phase 1)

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
