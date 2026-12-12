# Briefest Boxer

Highlights the reachable portions of entity hitboxes; in multicolor/gradient mode, the color corresponds to the distance from the player (relative).

### Gradient reachable surfaces

![Multicolor reachable hitbox highlights in an ancient city](docs/screenshots/multicolor-reachable-highlights.png)

### Single color hitboxes

![Green reachable hitbox highlights on horses and a smaller entity in a fenced enclosure](docs/screenshots/reachable-entity-highlights.png)

### Highlight controls

![Briefest Boxer settings with multicolor, opacity, blending, and partial-cover controls](docs/screenshots/highlight-settings.png)

### Entity checklist

![Searchable entity checklist with player, friendly mob, and hostile mob group toggles](docs/screenshots/entity-checklist.png)

### Gradient colors

![Separate nearest, middle, and furthest color settings](docs/screenshots/gradient-color-settings.png)

### RGB color picker

![RGB sliders, a hex input, and a color preview for the nearest gradient color](docs/screenshots/rgb-color-picker.png)

### Sulfur Cube trajectories (26.2)

Looking at an adult Sulfur Cube shows where a hit will send it. To aim for a spot, set a destination using the commands below. Parts of the cube will turn green to indicate where to hit in order for the cube to land within the destination box.

- `/sulfurtarget set <x> <y> <z> [radius]` sets a destination point (radius defaults to 1.5)
- `/sulfurtarget area <x1> <y1> <z1> <x2> <y2> <z2>` sets a destination area, inclusive like `/fill`
- `/sulfurtarget here [radius]` uses where you are standing
- `/sulfurtarget clear [all|destination|waypoints]` removes the destination and waypoints (default `all`)

You can also add waypoints, which are spots the cube has to touch, in order, on its way to the destination. Waypoints are numbered in the world and turn green when the current preview path passes through them. With waypoints but no destination, the cube can stop anywhere after the last one. If no spot on the cube works, the action bar says which waypoint (or the destination) the best spot misses, and by how far.

- `/sulfurtarget via add <x> <y> <z> [radius]` adds a waypoint at a point
- `/sulfurtarget via add area <x1> <y1> <z1> <x2> <y2> <z2>` adds a waypoint area
- `/sulfurtarget via add here [radius]` adds a waypoint where you are standing
- `/sulfurtarget via insert <n> ...` same as `add`, but inserts it as waypoint `n`
- `/sulfurtarget via remove <n>` and `/sulfurtarget via clear`
- `/sulfurtarget` lists the current route

### License

Licensed under [GNU LGPL 3.0](LICENSE) (`LGPL-3.0-only`). The incorporated GNU GPL 3.0 terms are included in [COPYING](COPYING).
