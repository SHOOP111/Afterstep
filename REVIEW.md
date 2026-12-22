# Afterstep 2.0.0 source review

The original source review covered the Java sources, Paper event and entity API signatures, build definitions, command permissions, configuration and packaging. Follow-up [GitHub Actions builds](https://github.com/SHOOP111/Afterstep/actions/workflows/build.yml) compile the project and run automated checks on hosted runners. The individual run summaries record test results and unit-test line coverage.

## Changes in 2.0

| Area | Risk | How the implementation handles it |
| --- | --- | --- |
| Player profiles | Adding two tactics shifts every later row of old experience. | The reader decodes the original eight columns into the expanded table. Independent binary fixtures exercise both earlier formats. The current format also validates plan lengths, response codes, bounds, counts and a checksum. A full profile test exercises all 240 decisions, 40 plans, 20 events and 48 areas under the 16 KiB limit. |
| Plan selection | A remembered move might bypass a cooldown or continue after its premise has disappeared. | The director masks unavailable moves on every decision. The playbook checks actual reactions, current scores and interruptions before advancing. A teleport clears active plans and traces. A cold search cannot enter a learned sequence. |
| Prediction | Forecasts can become self-confirming or consume too much server time. | Forecasts use two reusable 24-element buffers and stop after four actions. Up to six mutations compete when varying an existing plan. Recursive backups cache the row maxima and share the original 18-update allowance. Predicted outcomes never increment samples. |
| Changing habits | A formerly winning sequence could dominate indefinitely. | Unexpected player responses reduce plan priority. Negative outcomes reduce the priority of borrowed plans. Uncertainty, age and recent experience affect selection. A separate, reproducible reversal experiment compares an adapting playbook and a frozen one. |
| Physical clues | A hunter moving backward could mistake its own movement for a player response. A hidden target or projectile could leave a false route. | Response windows measure the player's displacement relative to the original bearing. Route observations require sight. Teleports and lost contact interrupt recording. Clues from sound discard spatial hints. |
| Scares and motion | A delayed sound could continue after an interruption, or repeated recalculation could produce circling. | Gesture sounds check that the performance is still active. A corner probe considers at most twelve nearby columns once per peek, retains two anchors and uses the existing path budget. The fallback works on open terrain. |
| Inspection | A count could be confused with a win rate or an emotion. | The insights command reports observed reactions and sequences with counts. Access to another player's profile uses the existing admin and visibility checks. |

## Earlier findings and changes

| Area | Risk found during inspection | Change |
| --- | --- | --- |
| Startup and reload | A malformed file could silently restore defaults and end active hunts. | Settings parses and validates a separate configuration before the plugin replaces its live settings. |
| Encounter ownership | Other plugins can stop an encounter, change worlds or call commands during a spawn or damage callback. | AfterstepPlugin reserves capacity before spawning, checks the reservation again before publishing a hunt and retains the identity of a damage source until the call returns. |
| Combat | A change of position during a warning could make the pose and actual attack disagree. Death, cancelled damage and reflected damage can occur during the same call. | Hunt records one aim, rechecks cover and range at impact and resolves the encounter after damage returns. HuntEvents distinguishes cancelled damage and checks the direct cause of death. |
| Perception | Fading an entire motion estimate pulled the search backward. A teleport could look like ordinary movement. | Trail integrates decaying velocity and keeps the final displacement. Teleport events interrupt ongoing observations. MotionModel checks nearby ground, obstacles and exits. |
| Hearing | A right-click could be recorded as a chest opening even if the interaction failed. Client-reported ground contact could produce inaccurate footsteps. | HuntEvents listens for an inventory opening and uses the container's own sound. Trail checks for a collision surface below the player's feet. |
| Search and tactics | Repeated forced decisions during a long search could crowd out recent meaningful choices. A lure could switch sides when the target turned. | Director treats a cold trail as one investigation and fixes the lure's orientation when it starts. DoorEncounter checks that the actual door still blocks the clue before each tap. |
| Routes | Simultaneous path requests could spike, and a blocked route could be retried unchanged. | PathBudget limits requests across hunters. Navigation rotates alternatives, rejects partial routes that make no progress and tries a detour before abandoning a plan. |
| Learning | A bad profile could break an encounter. Poor outcomes could fail to affect earlier decisions when untried tactics still had a higher score. | Memory preserves unknown or unreadable data. Policy gives decaying credit to recent decisions and bounds recursive updates. DodgeModel estimates lateral movement separately for normal and rush attacks. |
| Animation | Crossing horizontal could reverse a limb's rotation. Height changes could trigger stationary footsteps. Cleanup could stop at the first failed removal. | Rig uses fixed axes and attempts every removal. Gait separates airborne movement from grounded steps. Puppet prioritizes warning, strike and knock frames. |

## What remains uncertain

- The packaged JAR smoke test uses MockBukkit. A live Paper 1.21.4 server on Java 21 can behave differently.
- A valid standing column and a plausible chain of steps do not guarantee a complete native path. Changing blocks, doors and chunk availability can cut a route short.
- Client interpolation and latency can affect alignment between the model and the husk hitbox. Arm reach and head height are visual approximations.
- The path budget limits explicit native searches. It does not bound all entity, networking or server work. No throughput or player capacity has been measured.
- The learner can develop ineffective preferences. Recovery, difficulty and encounter pacing require experience in game to evaluate.
