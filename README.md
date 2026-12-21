# PersonalWorker (version 0.4)

Every player gets one personal worker (a Citizens NPC) that really walks, mines, crafts, farms, fights and builds.

## Needs
- Paper 26.3 server, Java 25
- Citizens (free): https://ci.citizensnpcs.co/job/Citizens2/ (a 26.3 build)

## Install
1. Put `Citizens` and `PersonalWorker-0.4.0.jar` in the server's `plugins` folder, restart.
2. `/worker create`, then hold the Worker Control Laptop and right-click it.
3. In chat you can also type: `worker, collect 64 coal` (no slash).

## What it does
- Mining: finds blocks nearby, explores, and DIGS DOWN / TUNNELS to find ores (coal, iron, copper, gold, redstone, lapis, diamond).
- Makes its own tools (up to iron) and its own crafting table / furnace if there is none. `/worker gear` = iron pickaxe, axe, shovel, sword.
- `/worker make <item> <n>`: mines, smelts, crafts. 
- Farming (`/worker farm`) with replanting, sugar cane, cactus, bamboo, melon, pumpkin; breeding (`/worker breed cow`).
- Guard: `/worker guard` stands at your spot (5 block radius) and fights hostile mobs. `/worker combat bodyguard` follows you and protects you.
- Building: `/worker build cottage|tower|mansion|castle [small|medium|large|mega] [wood]`, then `confirm`. Your own blueprints: plugins/PersonalWorker/blueprints/.
- Info panel on the right side of the screen (`/worker panel on|off`). Minecraft cannot show it on the left.
- `/worker clear` (or the red TNT button) cancels ALL tasks.
- Optional free AI (Gemini): set `ai.enabled: true` and `ai.api-key` in config.yml.

## Not built / limits
Fishing and kelp farms, interior decoration, material substitution questions, city districts,
working while you are offline, friends sharing, taking ingredients out of the dock chest.
If walking fails the worker can jump to the next spot (config: teleport-when-stuck). Turn it off if you prefer.
If the server stops while a furnace is smelting, the items stay in that furnace.

## New in 0.4
- Blueprints can use blocks with directions (ladders, chests, furnaces, doors) and water, lava and farmland.
- `collect sugarcane`, `collect cobblegen`, `farm kelp`.
- Ready-made blueprints: basehouse, sugarfarm, kelpfarm, stonefarm (separate files).
