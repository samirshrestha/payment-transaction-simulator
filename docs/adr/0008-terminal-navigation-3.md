# Terminal UI navigation: Navigation 3, not Navigation Compose

Terminal's UI has two destinations: an Idle/start-transaction screen and an in-progress-transaction screen. The in-progress lifecycle states content-swap within the second destination based on the engine's StateFlow, so they aren't destinations of their own. The original Terminal spec named Navigation Compose (`NavHost`) for this. We chose Navigation 3 instead: a `NavDisplay` over a back stack of `NavKey` routes held in Compose state (`rememberNavBackStack`).

- **It is stable.** Navigation 3 reached 1.0 in November 2025, so this doesn't build on a pre-release API.
- **The back stack is app-owned Compose state.** Navigating means adding to or removing from a list the app holds, which matches how the rest of the UI already works: render from observed state, rather than send commands to a separate navigation controller.
- **The choice costs nothing here.** There are only two destinations and no navigation code has been written yet, so there is nothing to migrate and little surface where the two libraries could differ in effort.
- **Learning value.** Part of the point of the Terminal App is practising current Compose and Coroutines/Flow, and Navigation 3 is the newer, state-driven API.

The trade-off: Navigation Compose is still the more common one in existing codebases and has more written about it, and this project won't demonstrate `NavHost`/`NavController`.

Status: accepted. Decided before the "Terminal: Compose UI wiring" ticket, which implements it.
