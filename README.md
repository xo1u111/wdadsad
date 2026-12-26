# xosvmability (Paper 1.21.11)

Port of viltrumitecore 1.12.5 + viltrumiteflight 1.7.0 (Fabric 1.20.1). Only xo1u and DSBV (by UUID) can see or use /ability and /powers, and only they can hold the selector item.

## Build
Push to GitHub, the workflow builds `target/xosvmability.jar` (Actions > build > artifact). Or `mvn package` with JDK 21.

## Resource pack
Zip `XosViltrumitePack.zip` (sounds + item models). Host it and set `resource-pack` / `resource-pack-sha1` in server.properties.

## /ability
block, grab, lock, chop, punch, thunderclap, barrage (toggle), charge_punch (toggle, 2nd call releases), dash, speed, drill (toggle),
boost (flight: steps through boostSteps, after the last wraps to the first), takeoff (takeoff or land), land, select/next/prev.

Ability Selector item (`/powers give ability_selector`): left-click = next, sneak + left-click = previous, right-click = use.
Order: block, grab, lock, chop, punch, thunderclap, barrage, charge punch, dash, speed, drilling.
Native bonus flight controls: double-tap jump = take off / land (sneak = take-off burst), sprint = accelerate, sneak = lock speed.

## /powers
on|off [player], stats, flight [on|off], give ability_selector, reload
