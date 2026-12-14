# JCode Workspace Separation, System Filter, and Dual Termux Terminal Plan

This plan separates remote repository management from sidebar project management, introduces a strict 3-mode storage filter (`Internal`, `External`, `Custom`) inside the sidebar, splits JCode into two distinct terminals (a Termux-style `$HOME`/`$PREFIX` top terminal and a draggable repo-scoped bottom terminal) with session copy controls, and ensures repositories cloned to external or custom folders run full Git workflows directly where they live.

### User Review & Critical Decisions

> [!IMPORTANT] All four clarifying choices from Phase 1 are locked in and drive the architecture below:

- **Shared `$PREFIX` Tooling**: Packages installed via `pkg` in the Top Termux Terminal live under JCode's shared `$PREFIX`, making installed CLI tools immediately available in the Bottom Project Terminal as well.
- **Top Terminal Flexible Sizing**: The Termux-style Top Terminal supports instant toggling between **Fullscreen** and **Half-Screen Overlay** (alongside close/dismiss that preserves the live session).
- **Non-Disruptive Sidebar Filter**: Switching the Sidebar `System` selector between `Internal`, `External`, and `Custom` filters only the project list shown in Manage Project and keeps the currently open editor untouched until you tap a project.
- **Tap-to-Select Session Copying**: Both terminals support tapping output/command lines to highlight selected entries for **Copy Selected**, alongside a one-tap **Copy All** session button.

---

### 1. Overview & Core Concept

- **What It Does**:
  - **Repository Manager (Top-Right Menu)**: Focuses strictly on remote Git providers, remote repo creation/listing, GitHub Actions dispatch, and cloning. Local project management is removed from this screen.
  - **Sidebar Project Explorer (`Manage Project` + `System` Selector)**: Houses all local project lifecycle actions (switch, create, rename, relocate, copy path, remove from list, permanent delete) filtered by `Internal`, `External`, or `Custom`. Internal mode strictly scopes to project repositories rather than exposing app runtime/system folders.
  - **Dual Terminal Experience**:
    - **Top Bar Terminal (Termux Mode)**: Opens at `$HOME`, recognizes `$HOME`, `$PREFIX`, `~`, and JCode user root paths, installs tools into `$PREFIX`, displays a classic Termux dark interface with quick-key bar, and switches between Fullscreen and Half-Screen views.
    - **Bottom Panel Terminal (Project Mode)**: Anchors at the currently active repository/project root and includes a smooth drag handle to resize height freely.
  - **Direct External & Custom SAF Git Workflows**: Cloning to External (`Android/data`) or Custom (SAF folder outside `Android/data`) leaves zero duplicate projects in Internal storage while keeping staging, committing, pushing, pulling, and branching fully operational.
- **Target Audience**: Android developers coding with JCode who manage multiple repositories across internal and external SD/shared storage while needing an authentic Termux-style environment for system tools.
- **Key Value**: Clean separation between remote hosting and local projects, strict privacy/safety around internal app directories, authentic Termux ergonomics without sacrificing fast in-repo commands, and friction-free Git operations on external folders.

---

### 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Sidebar System Filtering & Project Management**:
     - Open the left Sidebar -> pick `System`: **Internal**, **External**, or **Custom**.
     - The Manage Project list immediately updates to show only projects from that storage zone (with an explicit button in `Custom` mode to grant/attach a new external folder).
     - Each project card expands inline or via overflow actions for Switch, Rename, Relocate, Copy Path, Remove from List, or Permanent Delete (with exact-path confirmation).
  2. **Top-Right Menu -> Repository Manager**:
     - Tap the 3-dots overflow menu -> choose **Repository Manager**.
     - Screen opens directly to connected Git provider accounts, remote repository list, GitHub Actions, and **Clone** action—no local workspace list cluttering the view.
  3. **Top Termux Terminal Flow**:
     - Tap the Top Bar terminal icon -> opens the **Termux-Style Terminal Sheet**.
     - Starts at `$HOME` with prompt showing user & path (`~/ $`), extra hardware/shortcut key strip (`ESC`, `TAB`, `CTRL`, `/`, `-`, `~`, `$PREFIX`, `↑`, `↓`), runtime level badge, and a toggle icon in the header to shrink to **Half-Screen Overlay** or expand back to **Fullscreen**.
     - Running `pkg install <tool>` installs cleanly into `$PREFIX` and updates `$PATH`/installed binaries for both terminals.
  4. **Bottom Resizable Terminal Flow**:
     - Tap `Terminal` in the bottom Editor Status Bar -> expands the non-fullscreen Bottom Panel docked at the active repository folder.
     - Drag the top pill handle up or down to flexibly adjust height anywhere from compact input bar size up to 75% of screen height.
  5. **Copy Selected & Copy All Flow (Both Terminals)**:
     - Tap any terminal line to highlight it (tap more lines to add/remove from selection).
     - An action bar appears showing the selected count, **Copy Selected**, **Select All**, and **Clear**, alongside a persistent **Copy All** action to copy the full session transcript cleanly to clipboard.

- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Intentional dual-register craft — JCode's Material 3 IDE chrome outside, paired with an authentic high-contrast **Termux Obsidian** canvas for the Top Terminal (`#0B0D0F` background, `#D7F9E9` output, `#4ADE80` prompt & user path accent, `#FF6B6B` error highlights, `#161B22` extra-keys dock).
  - *Typography*: `JetBrains Mono` across both terminal transcripts, prompts, path previews, and extra-key caps; Material 3 display/label scale for controls using `sp` scaling.
  - *Component Styling & Layout*:
    - Respects `WindowInsets.safeDrawing`, `imePadding()`, and `navigationBarsPadding()` so keyboard input and extra-key bars never clip behind gesture navigation.
    - All interactive targets (drag handle hit zone, copy buttons, extra-key buttons, system filter chips, project actions) preserve a minimum `48.dp` touch target.
  - *Bilingual Localization*: All new labels, empty states, Termux header badges, copy feedback, and prompts dynamically render in English or Indonesian via JCode's runtime `AppStrings`.

- **Interactive Feedback & Motion**:
  - Smooth spring transitions when toggling Top Terminal between Fullscreen and Half-Screen or snapping resize bounds.
  - Tactile visual highlight on selected terminal lines, badge count indicator, and concise snackbar/banner confirmation on clipboard copy or Git sync completion.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1: Separate Session State & Command Scopes for Top vs. Bottom Terminals**
  - *Chosen Approach*: Maintain two independent terminal histories, CWD states, and line-selection sets in workspace state while sharing the underlying `TermuxPackageManager` (`$PREFIX`) and `LinuxRuntimeManager`.
  - *Why*: Users expect `cd` in the Top Terminal (`$HOME`/`$PREFIX`) never to overwrite the Bottom Terminal's repo CWD or mix command output logs, while still allowing installed `pkg` tools to work everywhere.
  - *Alternatives Considered*: Sharing one terminal buffer and resetting `cd` on open — rejected because switching between `$HOME` tooling and project commands would clobber context.

- **Decision 2: Strict Internal Root Filtering & Hidden Staging for External SAF Clones**
  - *Chosen Approach*: Keep `Internal` project listing locked strictly inside the dedicated user `workspaces` folder. When cloning to Custom SAF, perform JGit network staging in an internal non-workspace cache/bridge slot and export cleanly to the chosen SAF tree without registering or leaving any folder in Internal `workspaces`.
  - *Why*: Guarantees JCode runtime directories (`jcode_pkg`, `jcode_linux_runtime`, `$HOME`) never leak into the project list, and prevents duplicate internal projects when cloning externally.
  - *Alternatives Considered*: Cloning into `workspaces/` first and copying out — rejected because it created unwanted internal repo duplicates.

- **Decision 3: Incremental Bridge Sync Behind Custom SAF Git Operations**
  - *Chosen Approach*: Android restricts raw POSIX `.git` locks over SAF URIs, so JGit commits/pushes/pulls execute against the incremental bridge mirror paired with automatic pre/post sync to the user's Custom SAF folder—with zero UI prompts asking the user to "move to Internal".
  - *Why*: Satisfies full Git fidelity (`commit`, `push`, `pull`, `branch`, `diff`) directly from External & Custom folders transparently.

---

### 4. Technical Architecture & Data Strategy *(Technical Reference)*

- **Architecture & Component Diagram**:

```text
┌───────────────────────────────────────────────────────────────────────────┐
│                            JCode Workspace UI                             │
│                                                                           │
│  ┌──────────────────────┐   ┌───────────────────┐   ┌──────────────────┐ │
│  │ Sidebar Drawer       │   │ Top Bar Controls  │   │ Overflow Menu    │ │
│  │                      │   │                   │   │ (3-Dots)         │ │
│  │ • System Filter:     │   │ • Top Terminal ───┼─┐ │ • Repo Manager   │ │
│  │   [Internal|Ext|SAF] │   │   (Termux Button) │ │ │   (Remote Only)  │ │
│  │ • Manage Project     │   └───────────────────┘ │ │ • Accounts / LSP │ │
│  │   (CRUD/Switch/Del)  │                         │ │ • Terminal Lvls  │ │
│  │ • File Tree Explorer │                         │ └──────────────────┘ │
│  └──────────┬───────────┘                         │                      │
│             │                                     ▼                      │
│             │           ┌──────────────────────────────────────────────┐ │
│             │           │ Top Termux Terminal Overlay                  │ │
│             │           │ • Mode: [Fullscreen <-> Half-Screen]         │ │
│             │           │ • CWD: $HOME  | Access: $HOME/$PREFIX/User   │ │
│             │           │ • Termux Theme + Extra Keys + Tap-Line Copy  │ │
│             │           └───────────────────────┬──────────────────────┘ │
│             │                                   │                        │
│  ┌──────────▼───────────────────────────────────┼──────────────────────┐ │
│  │ Editor + Bottom Status Bar -> [Terminal]     │                      │ │
│  └──────────┬───────────────────────────────────┼──────────────────────┘ │
│             ▼                                   │                        │
│  ┌──────────────────────────────────────────────┼──────────────────────┐ │
│  │ Draggable Bottom Panel                       │                      │ │
│  │ • Drag Handle (Pull Up/Down Flex Height)     │                      │ │
│  │ • CWD: Active Project/Repo Root Only         │                      │ │
│  │ • Tap-Line Copy Selected & Copy All          │                      │ │
│  └──────────────────────────┬───────────────────┴──────────────────────┘ │
└─────────────────────────────┼────────────────────────────────────────────┘
                              ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                        ViewModel & Core Engines                           │
│                                                                           │
│  ┌────────────────────────┐   ┌────────────────────────────────────────┐  │
│  │ Command Engine         │   │ Storage & Git Autonomy Layer           │  │
│  │ • Project Scope Mode   │   │ • Internal: strictly /workspaces/*     │  │
│  │ • Termux System Mode   │◄──┤ • External: Android/data/*             │  │
│  │   ($HOME / $PREFIX)    │   │ • Custom SAF: Incremental Bridge Sync  │  │
│  │ • Shared pkg Registry  │   │ • Cloned SAF never copies to Internal  │  │
│  └────────────────────────┘   └────────────────────────────────────────┘  │
└───────────────────────────────────────────────────────────────────────────┘
```

- **Data Model & State**:
  - **Sidebar System Mode (`WorkspaceStorageMode`)**: Tracks selected sidebar filter (`INTERNAL`, `EXTERNAL_APP_DATA`, `EXTERNAL_SAF`) independently from `activeProject`, filtering displayed Manage Project entries without mutating open tabs.
  - **Dual Terminal State**:
    - *Project Terminal State*: `terminalLines`, `terminalCwdPath` (project root), `selectedTerminalLineIds`, `bottomPanelHeightDp`.
    - *Termux System Terminal State*: `isSystemTerminalOpen`, `systemTerminalWindowMode` (`FULLSCREEN` / `HALF_SCREEN`), `systemTerminalLines`, `systemTerminalCwdPath` (`$HOME`), `selectedSystemTerminalLineIds`, `isSystemTerminalRunning`.
  - **Termux Directories**: Dedicated `$HOME` directory and shared `$PREFIX` directory under JCode's private user space, exposed cleanly via `$HOME`, `$PREFIX`, and `~` resolution without polluting `/workspaces`.

- **Interactive Component & State Mapping**:
  - **Sidebar System Chips**: Tapping `Internal`, `External`, or `Custom` updates `sidebarSystemMode` and re-renders the filtered project cards; tapping `+ Open Custom Folder` launches the system document-tree picker and adds the SAF project directly under `Custom`.
  - **Sidebar Manage Project Cards**: Switch active workspace, rename in place, relocate between storage modes, copy exact path, remove from recent list, or permanently delete with strict root containment validation and typed confirmation.
  - **Repository Manager Screen**: Renders connected accounts, remote repository list, create-repo dialog, GitHub Actions runner, and Clone workflow—omitting all local workspace management cards.
  - **Top Terminal Overlay**: Launches from the Top Bar terminal action; toggles between Fullscreen (`fillMaxSize`) and Half-Screen overlay; provides Termux quick-key buttons (inserting characters or triggering command history), line-tap selection highlight, **Copy Selected**, **Copy All**, and live command execution rooted in `$HOME`/`$PREFIX`.
  - **Bottom Terminal Resize & Copy**: Dragging the top handle updates `bottomPanelHeightDp` clamped to safe min/max bounds inside `BoxWithConstraints`; tapping lines toggles selection for **Copy Selected** while header actions provide **Copy All**.

- **Key Sequences & Integrations**:
  - **External / Custom Clone & Git Sequence**:
    1. User picks `External (Android/data)` or `Custom SAF` in the Clone screen.
    2. If `Custom SAF`, JGit clones into isolated SAF bridge storage (not `workspaces/`), syncs all repository files to the selected SAF URI, registers only the SAF workspace, and opens it directly.
    3. Subsequent `git status`, `stage`, `commit`, `push`, `pull`, and `branch` operations auto-sync the SAF folder incrementally with zero prompt to move or import into Internal storage.
  - **Termux Command & `$PREFIX` Resolution**:
    1. Top Terminal resolves `~`, `$HOME`, and `$PREFIX` before path checks, permitting `cd`, `ls`, `mkdir`, `touch`, `cat`, `rm`, `cp`, `mv`, and `pkg` across JCode's user home, `$PREFIX`, and optional project paths.
    2. Installing via `pkg install <name>` writes package artifacts into shared `$PREFIX`, immediately surfacing executable status and versions in both terminals.
