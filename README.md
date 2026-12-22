# Afterstep 2.0.0

[![Build and test](https://github.com/SHOOP111/Afterstep/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/SHOOP111/Afterstep/actions/workflows/build.yml)
[Download the latest release](https://github.com/SHOOP111/Afterstep/releases/latest)

An original horror encounter for **Minecraft Java Edition on Paper 1.21.4 with Java 21**. The hunter uses vanilla sounds and 24 block displays. Players can join with an ordinary client. All decisions and learning happen on the server.

You shut a door behind you. Two taps come from the other side. The next one takes just long enough that you almost reach for the handle.

**New in 2.0** · The hunter can build a plan around your reaction. If you often turn toward a copied footstep, it might try a lure followed by a flank. Ignore the sound and it can abandon the sequence. It also looks around corners, backs away while watching you and can learn the exits you favor. Use `/afterstep insights` after a few hunts to see which patterns it has picked up.

## Installation

1. Download **Afterstep-2.0.0.jar** from [GitHub Releases](https://github.com/SHOOP111/Afterstep/releases). Choose the plugin JAR under Assets. The source archives contain the development project.
2. Stop your Paper 1.21.4 server and place the JAR in its `plugins` folder. Keep only one version of Afterstep installed.
3. Start the server on Java 21. The plugin targets the standard Paper main thread.

The first startup creates `plugins/Afterstep/config.yml`. The supplied file enables natural encounters. For command-only play, set `natural.enabled` to `false`. Use `/afterstep reload` to apply changes. For a first encounter, stand on connected ground in Survival or Adventure, outside Peaceful difficulty, and use `/afterstep start`. Keep the Hostile Creatures volume audible for direction cues.

## Automated builds

[GitHub Actions](https://github.com/SHOOP111/Afterstep/actions/workflows/build.yml) runs on pushes to main, pull requests, version tags and manual dispatch. Select **Run workflow** to build on a GitHub-hosted Ubuntu runner. The workflow uses Temurin 21, validates the Gradle wrapper, compiles the plugin and runs JUnit tests. A separate MockBukkit suite loads the packaged JAR without the project classes on its classpath. It checks startup, shutdown, permissions, commands, preferences and reload behavior.

Successful builds provide the **Afterstep** artifact containing the JAR and its SHA-256 checksum. The **test-reports** artifact includes JUnit results and unit-test coverage. Missing suites or skipped tests block publication. A matching version tag such as `v2.0.0` publishes the tested artifact as a release. In-game animation, pathfinding and balance still need live playtesting.

### What the checks cover

| Suite | Scope |
| --- | --- |
| Hunt simulation | Ticks the hunter with simulated terrain, paths and entities. Checks warnings, combat, cover, doors, missed clues, interruptions and removal of the rig. |
| Learning and persistence | Checks how decisions receive credit, how much recursive work is allowed, and how profiles survive saves, upgrades and corrupted bytes. |
| Player adaptation | Tests changes in player responses, route preferences, interruption, plan selection and execution. The Actions summary compares a learning playbook with a frozen copy on the same scripted choice task. |
| Configuration and motion | Exercises settings boundaries, sight and sound conditions, joint geometry and the shared path budget. |
| Packaged plugin | Starts the actual release JAR in MockBukkit, runs commands and verifies shutdown. |

## Upgrading from 1.x

Keep your current config. The [distributed configuration](src/main/resources/config.yml) shows the new optional keys. Missing values use defaults, with one exception for safety. A file that omits `natural.enabled` leaves spontaneous hunts off. Empty files, unknown keys, invalid types and out-of-range numbers are rejected. A failed reload leaves existing hunts and settings in place. A successful reload ends encounters using the previous settings and restarts join grace.

Back up player data before upgrading. The plugin imports version 1 and 2 profiles, preserves the old eight tactic columns and writes format 3 on the next learning save. Older plugin versions cannot read format 3. Damaged or unknown formats remain untouched until the player explicitly uses `/afterstep forget confirm`. During that time new learning lasts only for the current encounter.

The new `learning.routes`, `learning.strategies` and `hunt.suspense` settings default to true even on an existing server. Disable route memory before starting if you prefer to avoid storing coarse location-derived data.

## Commands

The alias `/haunt` accepts the same commands.

| Command | Result |
| --- | --- |
| `/afterstep start` | Begin a manual hunt. Bypasses natural timing, world and light rules. |
| `/afterstep stop` | End your encounter and keep completed observations. |
| `/afterstep status` | Show activity, contact, health and time left. When idle, see eligibility and the natural cooldown. |
| `/afterstep memory` | Show hunt history, decisions, replay counts, retained plans, attempted variations, observed areas and the latest significant event. |
| `/afterstep insights` | Show up to three favored sequences, the player reactions that link their moves, a common response and the most effective observed scare. |
| `/afterstep off` or `/afterstep on` | Persistently disable or allow hunts for yourself. Disabling ends an active encounter. |
| `/afterstep forget confirm` | Stop the hunt and delete your profile. Opt-out and the natural cooldown remain. |
| `/afterstep list` | List active encounters for players visible to the administrator. |
| `/afterstep stopall` | End all active and pending hunts, including those of hidden players. Natural rolls remain enabled if configured. |
| `/afterstep reload` | Validate and apply the configuration. |

Administrators and console can append an online player name to `start`, `stop`, `status`, `memory` or `insights`. For example, an administrator can enter `/afterstep start Alex`. A player who opted out must personally switch hunts back on.

| Permission | Default | Effect |
| --- | --- | --- |
| `afterstep.play` | Everyone | Start a manual hunt for yourself. |
| `afterstep.natural` | Everyone | Be eligible for spontaneous hunts. |
| `afterstep.exempt` | Nobody | Block manual and spontaneous hunts. |
| `afterstep.admin` | Operators | Target other players, list and stop hunts, reload and start manually. |

Players always have access to their own stop, memory, status and preference controls. Each player can have one encounter. Spawn attempts have a five-second throttle.

## What the hunter can do

- **Follow evidence.** It starts with an approximate location. Head direction, visibility, light, invisibility and sneaking affect sight. Walls muffle footsteps, mining, containers and other noises. After visual contact ends, the hunter projects a short distance ahead and searches outward from the last clue. Two audible clues can suggest a new direction.
- **Change its approach.** It can shadow, hook left or right, intercept, lure, feint, rush, ambush, fade back or peek. The opening lasts about seven to eleven seconds unless the target provokes it. A rush has a warning, an endurance cost and a recovery period. A blocked pursuit can trigger a detour.
- **Test a corner.** It looks for neighboring patches of covered and exposed ground, steps out and pulls back when spotted. Open terrain leads to a short sideways movement. A retreat can send it backing away with its head still turned toward you.
- **Wait for a reaction.** It can hold its breath, mirror a head tilt with a short delay, exhale, scrape the ground or make footsteps recede while it stays still. After a noticeable reaction, it leaves more silence before the next attempt.
- **Mimic a rhythm.** It remembers up to five sounds it heard. It can echo the timing from one side and approach from the other. When a closed door blocks its clue within reach, it may stop to knock. Opening the door or damaging the hunter interrupts the gesture. It never needs to open or break the door.
- **Move physically.** An invisible husk supplies collision, health and native navigation. Its regular goals are removed. Planted feet, two-bone inverse kinematics, damped joint rotation, breathing, blinks and jaw movement animate the body. It ducks under low ceilings and tucks its feet when airborne. The walking body never teleports to catch up.

### Surviving a hunt

Break sight and sneak. While hidden, throw a snowball or egg or land an arrow against a block away from you. An audible impact can draw it off for about two seconds. Sight or a sufficiently close new sound can interrupt a diversion. A stare can briefly freeze the hunter. Holding eye contact may provoke a charge.

Listen for the chain snap. The hunter commits to its aim for ten ticks. A rushing hunter may take a short physical lunge during that warning. Sidestep, take cover, block or deal at least two points of final damage to interrupt the swing. At impact the hunter rechecks reach, direction and solid cover. Aim at the torso. The arms and mask extend beyond the ordinary husk hitbox. Other players can see and fight the creature. Only its target receives the custom sounds and darkness effect. A slain hunter drops no loot or experience.

## What it learns

Each target has a separate profile in the player's persistent data. When learning is enabled, the plugin saves it every 600 ticks and at the end of the hunt. Each profile fits in 16 KiB. Raw positions, sound clips, active plans and current tracks expire with the encounter. The profile includes coarse area fingerprints, short sequences, response counts and recent event summaries. Everything stays on the server.

1. **Movement.** It blends general movement frequencies with the last one or two turns and the routes ahead, left and right. It checks the ground and obstacles before predicting a turn, stop or reversal. Teleporting interrupts the observation.
2. **Glances.** While it can see the player's eyes, it estimates the chance that the player will look back in each half-second interval. Repeated examples let it freeze before an expected glance. Losing eye contact behind a wall ends the observation without counting a missed glance.
3. **Sidesteps.** After at least three tracked swings of one type, repeated lateral movement can shift the next aim by up to about 22 degrees. Inconsistent dodges reduce the adjustment. Regular and rushing attacks keep separate estimates. The aim stays fixed after the warning.
4. **Tactics.** A table of 24 contexts and ten tactics learns from progress, exposure, distractions, attacks, injuries, stalled paths and outcomes. Consistent errors in one direction increase the learning rate for a decision. Oscillating errors reduce it. One uninterrupted cold search counts as a single investigation.
5. **Recursive updates.** A decision can give some credit to recent choices. When the value of a situation changes, the hunter revisits surprising earlier decisions that led to it using remembered transition frequencies and rewards. A successful rush can make a preceding feint more attractive. A visited set, a depth limit and a shared budget of 18 extra updates per decision bound the work. Replays never count as new observations.

6. **Plans.** The hunter keeps up to 40 sequences of two to four moves per player. It remembers side, tempo and the observed reactions between steps. An expected glance can bring the next step forward. Losing sight, missing a reaction or finding the next move unavailable can break the plan. Interruptions and completed sequences are counted separately from hits.
7. **Forecasts and experiments.** A small model estimates how often each move led to a different situation and what reward it earned. It projects several possible outcomes for a sequence, discounting weak evidence. During exploration it can combine separately observed steps, swap a plan's ending, substitute a move or vary side and timing. Only executed moves train the model. New sequences compete for space based on results, consistency and recency.
8. **Adapting to change.** Fast and slow reward predictors compete on each real outcome before updating. When the fast estimates become more accurate the hunter can revise its preferences sooner. Surprising outcomes encourage experiments. The last 20 significant decisions also influence similar situations. A rush after a successful distraction can have a different history from a rush after an ignored one.
9. **Familiar places.** The hunter keeps up to 48 world-specific fingerprints for areas five blocks wide, five deep and four high. It remembers witnessed exits, places where cover cut off sight and areas where it took hits from the visible target. Repeated evidence can influence interceptions, ambushes and search direction. Tied exits give no directional advantage. A fresh sound replaces the old route hint. No coordinates appear in commands.
10. **Suspense.** The hunter learns separate preferences for five gestures or sounds depending on whether you were watching. It looks for a change in direction, a stop, an approach or a retreat during an uninterrupted observation. These are behavioral clues. They cannot establish a player's feelings or whether a particular scare caused a reaction.

### Reading the hunter's memory

An example line from `/afterstep insights` is `Midrange · lure [turned toward the lure] → rush · seen 3×`. The number counts witnessed sequences, including unsuccessful attempts. The hunter may abandon the rush if the distraction fails or if the opening, stamina or cooldown rules prevent it. `/afterstep memory` shows completed plans, attempted plans and tried variations. A completed plan can still miss.

The hunter can discover combinations of its ten physical tactics. Its Java code, senses, attack limits and available movements remain fixed. A particular hunt may teach it very little. The [learning experiment](src/test/java/dev/afterstep/ReversalTest.java) isolates whether the playbook adapts when the better of two follow-ups changes. The comparison uses 32 paired runs of 60 scripted trials, with identical outcome draws and initial experience. It measures this specific learning task. It cannot predict a live catch rate.

## Tuning

Durations in the [configuration file](src/main/resources/config.yml) use seconds at 20 ticks per second unless stated otherwise. Natural cooldowns use wall-clock time and survive a reconnect.

| Setting | Default behavior and limits |
| --- | --- |
| `natural.enabled`, `worlds` | Enabled in the supplied file. An empty list selects normal overworlds. Supply exact world names to override. |
| `natural.interval`, `chance`, `join-grace` | A 24% chance every 40 seconds after 100 seconds plus a stagger of up to one interval. Limits are 5–3600 seconds, 0–1 and 0–86400 seconds respectively. |
| `natural.max-light`, `caves-by-day` | Block light at most 7 at night or underground with zero sky light by day. Allowed light is 0–15. |
| `natural.cooldown` | Wait 900 seconds after a hunt before another natural start. Accepts 0–604800. |
| `hunt.max-active` | Three encounters, adjustable from 1 to 12. Each adds one walking mob and 24 displays. |
| `hunt.duration`, `lose-trail-after` | End after 240 seconds, 32 seconds without evidence, or separation beyond 68 blocks. Accepts 30–1800 and 6–180 seconds. |
| `hunt.health`, `damage`, `speed` | 36 health points, 6 damage before armor and normal speed. Limits are 1–256, 0–40 and 0.5–1.6. Zero damage keeps the swing and its sound. |
| `hunt.lunge`, `echoes`, `knock` | Enabled independently. Disabling echoes also disables the lure tactic. |
| `hunt.volume` | Custom sound multiplier 0.8, adjustable from 0 to 2. Zero silences custom sounds and disables lures. |
| `hunt.darkness`, `darkness-cooldown` | A close reveal can cause 48 ticks of darkness, with a 50-second cooldown adjustable from 15 to 300. Disable darkness independently of sound. |
| `learning.enabled` | Set to false to keep using existing estimates while freezing learning and statistics. |
| `hunt.suspense` | Enabled. Disable to remove adaptive performances. Normal footsteps, doors and combat cues have independent controls. |
| `learning.strategies` | Enabled. Disable to suspend sequence discovery and execution while keeping individual tactics. |
| `learning.routes` | Enabled. Disable to stop recording and consulting area fingerprints. Existing data is retained until the player forgets the profile. |
| `learning.exploration`, `planning-depth` | Base experiment probability 0.10, adjusted up to 0.5. Zero disables deliberate experiments. Recursive depth defaults to four, adjustable from zero to six. Zero turns off backward credit updates. Sequence learning has its own switch. |
| `performance.paths-per-tick` | At most four explicit path searches across all hunters per tick, adjustable from 1 to 24. Waiting for a turn carries no failure penalty. |
| `performance.pose-interval` | Nearby poses update every two ticks, adjustable from 1 to 5. Distant poses update less frequently. Attack and knock gestures use every tick. |

## Operating limits

The [source review](REVIEW.md) records the issues addressed and remaining uncertainties.

Natural encounters skip sleeping, gliding and mounted players. Leaving the world, disconnecting, becoming ineligible or disabling the plugin ends the encounter. Any darkness already applied expires naturally. Other plugins may cancel creature spawns, display movement or damage. A missing display ends the hunt to prevent an invisible attacker.

The spawn search looks for connected ground at least ten blocks away and avoids appearing in the player's direct view. A small sealed room, a boat, complex terrain or a platform over the void can prevent a start. Pathfinding can still fail in a changing world. If entity traffic is high, reduce `hunt.max-active` first, then increase `performance.pose-interval`. Server load, balance, motion and interactions with other plugins remain unverified in game.
