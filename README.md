# Orbital Airstrike

Fishing rods that call down an orbital airstrike of mobs wherever you look. Hand out single-use "Orbital Airstrike Cannon" rods, choose which mob falls, how many, and how far they scatter, and watch them rain from the sky.

- Minecraft 1.21.11, Fabric Loader 0.16.0 or newer, Fabric API
- Download: https://modrinth.com/mod/orbital-airstrike

## How it works

1. Cast the rod like normal. Nothing spawns yet.
2. Aim at a block (up to 300 blocks away).
3. Click again to reel in. The strike lands where you are looking.

Every configured rod is single-use and disappears right after it fires. Mobs dropped from height die when they hit the ground, and their drops and XP are removed. Rods with no mob set behave like ordinary fishing rods.

## Commands

Requires operator permission (level 2). Hold a fishing rod in your main hand for the settings commands. Durations are in seconds; effect level 1 = amplifier 0.

Give ready-made rods:

```
/orbitalairstrike give <rods 1-36> <mobs 1-1000> <spread 0-100> <height 0-300> <mob> [effect] [duration] [amplifier 0-255]
```

Example: `/orbitalairstrike give 2 30 8 50 minecraft:zombie minecraft:speed 60 3`

Scatter mode: add `scatter <ticks>` right after the mob, or put the tick count as the last argument after an effect. Every mob then spawns at a random moment within that time, like a real airstrike instead of all at once.
Examples: `/orbitalairstrike give 1 1000 25 100 minecraft:strider scatter 100` or `... minecraft:strider minecraft:wind_charged 60 0 100`

Configure the rod you are holding:

| Command | What it does |
| --- | --- |
| `/orbitalairstrike mob <entity>` | Mob to spawn (any entity, modded ones too) |
| `/orbitalairstrike count <1-1000>` | Mobs per strike |
| `/orbitalairstrike height <0-300>` | Blocks above the target they drop from (0 = spawn at the target) |
| `/orbitalairstrike spread <0-100>` | Scatter radius in blocks |
| `/orbitalairstrike interval <0-200>` | Ticks between mobs. 0 = as fast as possible (up to 100 per tick) |
| `/orbitalairstrike scatter <0-1200>` | Scatter mode: every mob spawns at a random moment within this many ticks (0 = off, 20 ticks = 1 second). Overrides `interval` |
| `/orbitalairstrike effect add <effect> <level> <seconds>` | Potion effect for every spawned mob (repeatable) |
| `/orbitalairstrike effect clear` | Remove all effects |
| `/orbitalairstrike info` | Show the held rod's settings |

Mobs take normal fall damage unless the strike has `height` 0 or you add `slow_falling` / `resistance`. When `height` is above 0, dropped mobs are killed as soon as they touch ground, water, lava or any solid block.

## TNT strikes

`minecraft:tnt` works as the mob: TNT falls without a fuse running and explodes the moment it lands. Whether it breaks blocks follows the world's normal TNT rules. Many TNT at once is heavy on the server, so use `scatter` for big counts.

## Optional creative tab (client)

Put the same jar in your own client `mods` folder (with Fabric API) to get an **Orbital Airstrike Cannon** creative tab:

- Click **+** to save a command under a name you choose.
- Click a saved button to run it and get the rod.
- Click **-** to turn on delete mode, then click a saved button to remove it.

Saved commands are stored in `config/orbitalairstrike-saved.json`. The command is sent to the server as you, so you must be an operator. Other players need nothing installed.

## Installation

Put the jar in the server's `mods` folder together with Fabric API (same 1.21.11 build). Install it on the client only if you want the creative tab.

## Building from source

```
sudo pacman -S jdk21-openjdk gradle   # or your platform's equivalent
# verify the versions in gradle.properties at https://fabricmc.net/develop (1.21.11)
gradle wrapper                         # one time
./gradlew build
```

The jar is `build/libs/Orbital-airstrike-1.0.0.jar` (not the `-sources` one).

## Notes

- Large strikes spawn up to 100 mobs per tick so big volleys do not freeze the server. Use it with care on shared servers.
- Status: untested source. Please report problems on the issue tracker.

## Credits and license

Orbital Airstrike by East SMP. Licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/): you may use and modify it, but you must credit East SMP, link to https://modrinth.com/mod/orbital-airstrike, link the license, and say if you changed anything.

## Ring pattern
Spread is the strike radius in blocks and every 1 block is one ring (ring k is k blocks from the target, ring 1 in the middle).
The mobs are shared out big, small, big, small... Radius 8 uses exactly: 180, 60, 170, 70, 160, 80, 150, 130 (of 1,000 mobs).
Other radii keep the same swing (big rings 180, 170, 160...; small rings 60, 70, 80...). Whatever the mob count, the
rounding makes the ring shares add up to it exactly. Spread 0 drops everything on one spot.

With `scatter` on there are no rings: every mob lands at a random spot inside the radius at a random moment (the original scatter). Rings are only used when scatter is off.

Same-time strikes: with scatter 0 and interval 0 the whole volley spawns on the same tick, falls at the same speed from the same height and lands (and explodes, for TNT or Wind Charged mobs) together. Very large volleys cause a short lag spike when they spawn. Uneven ground can make some mobs land a tick or two apart.

Everyone explodes together: in all-at-once mode (scatter 0, interval 0) mobs that land first wait on the ground until the whole volley is down, then the
whole volley dies / lights its fuse on the same tick, so TNT and Wind Charged bursts go off together even on uneven ground.
If some mobs have not landed 1 second after the first, the whole volley goes off anyway, stragglers included, all on the same tick. Scatter and interval modes still go off mob by mob.

Timing: the volley goes off on the same tick the last mob lands (longest wait SYNC_TIMEOUT_TICKS = 20, 1 second after the first landing). Bodies are held 19 ticks before they are removed, which is when Wind Charged bursts go off.

No death puff: bodies vanish silently on landing (the Wind Charged burst effects are untouched).


## License

This project is licensed under the Creative Commons Attribution 4.0 International License (CC BY 4.0).

[Orbital Airstrike](https://modrinth.com/mod/orbitalairstrike)  
CC BY 4.0 — Credit: @Hongs4447

Copyright (c) 2026 hongs4447

You are free to share and adapt this project, provided appropriate credit is given.

https://creativecommons.org/licenses/by/4.0/
