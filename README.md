# OaksCinematics

A Paper 26.3 (Java 25) plugin for in-game cutscenes: a camera the player looks through, film bands, fades, titles, sound
and a walking body, without mods. Made for the Friendly Oaks server.

- Each scene is a folder in `plugins/OaksCinematics/scenes/`: `scene.yml` (times, texts, sounds) and `points.yml` (places marked in the game).
- `kind: shots` is any scene made of camera points. `kind: walk` is the arrival of a new player.
- `extends: other-scene` takes everything from another scene and only holds what it changes.

## Make one
1. `/cutscene new my-scene`
2. Stand where the camera should be and run `/cutscene camera my-scene`, several times.
3. `/cutscene play my-scene`. Then tune `scene.yml` and run `/cutscene reload`.

`/cutscene check my-scene` tells what is missing.

## From another plugin
`play(Player, String)` or `play(Player, String, Runnable)` in the main class.

## Build
`JAVA_HOME=<jdk 25> PAPER_LIBS=<folder of a started Paper server> bash build.sh` compiles, runs the checks and prints the jar.

## Not included
This is a copy of the code for review. The otter of the arrival uses a purchased model, so its poses (`otter.txt`) are not here
and `walk.otter` is 0. The songs, logos and textures of the server's resource pack are not here either, and the places in
`points.yml` are examples. It only enables on the server's own testing port for now.
