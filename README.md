# DexVNC

A VNC viewer built for **Samsung DeX** and real desktop work: a Galaxy S23 Ultra, a
USB keyboard and mouse, an external monitor, and a TigerVNC desktop on a server.

Unlike touch-first Android VNC apps, DexVNC:

- uses **TigerVNC's own protocol engine** (ContinuousUpdates + Fence, pipelined updates,
  multi-threaded Tight/JPEG decoding), the same engine as the TigerVNC desktop viewer;
- presents frames through a native SurfaceView path with dirty-rectangle blits and
  1:1 pixel mapping (the remote desktop is resized to the exact window size);
- draws the cursor with the system pointer (remote cursor shape, zero network lag);
- sends **keysyms** from your keyboard layout (AltGr, dead keys, any server layout)
  and captures system shortcuts (Alt+Tab, Super) in DeX;
- keeps the session alive while you switch DeX windows.

Status: in development. See [docs/PLAN.md](docs/PLAN.md).

## Documentation
- [docs/PLAN.md](docs/PLAN.md): decisions, milestones, targets
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): design contract
- [docs/RESEARCH.md](docs/RESEARCH.md): why existing Android clients are slow (with evidence)
- [docs/ENVIRONMENT.md](docs/ENVIRONMENT.md): measured baseline of the target setup

## License
GPL-3.0-or-later. Includes TigerVNC (GPL-2.0-or-later), libjpeg-turbo (BSD-style/IJG),
pixman (MIT).
