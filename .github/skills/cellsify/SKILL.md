---
name: cellsify
description: "Build, drive, and verify Cellsify projects from the editor with the pez.cellsify userscript library: projects as data, push and pull, save into the app's project list, open a project from it and work in the app's current project, evaluate through REPL cells, look at the user content frame, get out of a crashed frame (sad face) or stuck timers. Use when: working with Cellsify, cellsify.com, pez.cellsify or userscripts/pez/cellsify.cljs, building or changing a Cellsify project, sheet, cell, formula, named ref, control (grid, button, timer, canvas) or action, evaluating forms inside Cellsify, cellsify_life.cljs, reverse engineering Cellsify messages or export text, or updating the library in Epupp."
---

# Cellsify

Cellsify is a Scittle spreadsheet at cellsify.com. `pez.cellsify` is an Epupp userscript that auto-runs on `https://cellsify.com/app/*` and lets you build and drive Cellsify projects from the editor, as data.

## The system

Two frames, one project.

- **The app** is the top frame at `cellsify.com/app`. Epupp, the REPL, and `pez.cellsify` live here. The app keeps the project list and saves the open project into its current project only when asked.
- **The user content frame** is a cross-origin frame on `cellsify-usercontent.com`. The grid lives there and formulas, timers, and actions run there. Epupp cannot run inside it, and agents cannot click in it.
- The two talk over `postMessage`. `pez.cellsify` speaks the same messages the app does, so from the REPL you can import a project, export it, reload the frame, and answer `:api-server` actions.
- A project is data: `:project/version`, `:project/meta`, and `:project/inputs`, a map from coord to input. Cellsify's export text is its serialization.
- Values come back to the editor through the **REPL cells**: a timer and the eval cell in the var sheet. `evaluate` queues a form, the timer fetches it, the eval cell evaluates it, and the next tick brings the value back.

## Sources of truth

Each kind of knowledge has one home. Read the one the work needs.

| Need | Read |
|------|------|
| The API: what each function takes and returns | `userscripts/pez/cellsify.cljs`, whole file, with its `(comment ...)` |
| A complete project built as data (toolbar, named refs, timer, canvas with pointer events) | `live-tampers/cellsify_life.cljs` |
| A small project built as data (named ref, click counter, a button the editor answers), pushed and driven one form at a time | `live-tampers/cellsify_kitchen_sink.cljs`, its `(comment ...)` |
| The API tried on the app's current project, one form at a time, plus `saved-projects` and `delete-projects!` | `live-tampers/cellsify_playground.cljs`, its `(comment ...)` |
| Names for things (user content frame, the app, input, coord, named ref, REPL cells, eval cell, ...) | `dev/vocabulary.md` |
| Writing formulas, controls, and actions | [references/formulas.md](./references/formulas.md) |
| Messages, export text, and how the user content frame behaves | [references/protocol.md](./references/protocol.md) |
| Epupp, Scittle, the FS API | the **epupp** skill when available, otherwise `docs/epupp-README.md` and `docs/repl-fs-sync.md` |

Use the vocabulary's words in code, docstrings, and talk. Before naming something new, check `dev/vocabulary.md`.

## Getting a REPL

Use the Backseat Driver Epupp session connected to the cellsify.com tab (`epupp` in PEZ's setup; `clojure_list_sessions` tells). The tool's `namespace` parameter does not switch the Epupp session's namespace, so evaluate `(in-ns 'user)` first, then call `pez.cellsify/...` fully qualified or `(require '[pez.cellsify :as c])`.

Every operation returns a promise of Clojure data. Return the promise from the evaluation and the tool shows the resolved value. Pass functions to `.then`: `(.then p :kw)` silently passes the value through unchanged.

## Build, push, verify

1. **Build the project as data.** Start from `new-project`, then `add-sheet`, `set-input` at a `coord`, with `formula` for formula inputs, `name-cell` for named refs, and `add-repl-cells` last so `evaluate` works. Keep builder functions pure and parameterized, the way `life-project` is.
2. **Reload, then push.** `(-> (reload-user-content!) (.then #(push! project)))`. Reloading stops every timer from earlier projects, including old REPL timers, and waits until the app has loaded its own project into the frame. A push made before that gets overwritten.
3. **Verify.**
   - `evaluate` returns the value of a form inside Cellsify, named refs included: `(evaluate '[running generation (count board)])`. Errors reject with Cellsify's own message.
   - `pull` returns the open project as data, including state that actions wrote. Actions write formula inputs, so a counter reads back as `"=13"`; `input-form` turns an input back into data.
   - `look` returns a screenshot of the user content frame as an image data URL.
4. **Iterate** by changing the builder and repeating step 2. A push lives only in the user content frame: the project list does not see it, and a page reload brings back what the app last saved.
5. **Keep it.** `(push-new! project)` reloads user content, creates a project in the app named after the project, pushes, and saves, so the project gets its own entry in the project list. `(save! "name")` saves the open project again when it and the app's current project both have that name.

`push!` uses the same `:import-project` message as the app's Import Project, which the app's welcome page lists as a paid-subscription feature.

To change a project that already holds state worth keeping, pull, modify the data, and push it back. `push!` replaces whatever project is open, so ask PEZ before replacing a project you did not push yourself.

Clicks and pointer events need PEZ: ask him to click, then check the result with `evaluate` or `pull`. Timer actions run without help.

## Work in the current project

The library also works in a project the app already has. `(current-project-name)` returns the app's current project. `(open-project! name)` reloads user content and opens that project from the project list, the way clicking its card and Load does; it becomes the app's current project and the open project. `(add-repl-cells!)` gives the open project the REPL cells by pull, add, and push, and does nothing when they are there. That push leaves the project's own timers running beside the pushed ones until the project is saved and opened again.

When the user content frame crashes (Chrome's sad face over the grid, `pull` times out) or timers are stuck, `(open-project! (current-project-name))` gets out of it and stays in the current project. Unsaved changes are lost. `reload-user-content!` alone lands on "welcome", whichever project was current.

## What holds

- **PEZ agrees to the terms after every page load.** At every page load the app shows its Terms and Conditions and waits for "Agree and continue" before it shows the project list or the user content frame. It keeps the agreement only in memory. Leave agreeing to PEZ.
- **Reload before every push.** Timers outlive their project on import and keep acting on the new one, and switching projects in the app's own UI leaks the old project's timers the same way. Every push without a reload adds another set. Reloading user content is the only thing that stops them; `open-project!` reloads and brings back the project you name.
- **Saves go into a named current project.** At page load and after a reload of user content, the app loads "welcome" into the user content frame and makes it the current project, whichever project was current before. Saving a draft creates a new project every time. `save!` refuses unless the open project and the current project both have the name you give it. To save a saved project again after a reload, open it with `open-project!` first. A project renamed in the app keeps its old name inside, so `save!` refuses it.
- **The open project carries REPL cells before you evaluate.** `evaluate` rejects with "No REPL cells answered" when they are missing or their timer has died; reload and push a project built with `add-repl-cells`, or open the current project again and run `add-repl-cells!`. The REPL cells take X9Y10 and X10Y10 of the var sheet, so keep project cells off those two.
- **`evaluate` reads.** It answers one form per tick (100 ms). Forms travel as printed text, so they hold only readable data. State changes go through actions or `push!`.
- **Cells that other cells read stay error-free.** A formula reading an erroring cell errors too, and a timer that reads one stops for good. Recover with reload and push.
- **Big boards are fast on one canvas.** When you want real cells, give the grid its values with a `:data` template and let each cell's format read only `L0`, so a step recomputes only the cells that changed. Keep cell formats from reading a value that changes every step, and prefer one action that writes one value over many `:set` actions. The numbers are in [references/protocol.md](./references/protocol.md); `life-cells-project` in `live-tampers/cellsify_life.cljs` is the worked example.
- **Collections are formula inputs.** Plain inputs parse only scalars; `"=#{[1 2]}"` holds a set, `"#{[1 2]}"` does not.
- **Scittle is not full ClojureScript.** It has no `swap-vals!`, for example. In a `^:async` function, an `await` that is one of several forms of the function body is not waited for, and the function returns at once; awaits inside a `let` (bindings or body) or a `do` are. Put awaits in a `let`. Check in the REPL before relying on a core function.

## Secrets

The app's store (IndexedDB `user-data`, `keyvaluepairs`) holds PEZ's OpenAI API key in plain text, in `system-settings`. Never read, print, export, or capture it. Touch the store only through `saved-projects` and `delete-projects!` in `live-tampers/cellsify_playground.cljs`, which read and write only the key `projects` and the keys of the projects being deleted, and leave everything else in it alone. Cellsify has no delete of its own. Everything `pez.cellsify` needs travels as messages.

## Changing the library

`userscripts/pez/cellsify.cljs` is the source. After editing it:

1. Load the file in the REPL to update the running library. `!wire` is a `defonce` and `listen!` replaces its own message listener, so reloading the file keeps pending requests and does not double the listener.
2. Save it to Epupp so the next page load gets it. With REPL FS Sync enabled for the tab, evaluate `(epupp.fs/save! "<the whole file text>" {:fs/force? true})`, where the string literal is the file's text (Scittle in the page cannot read local files). The `bb upload` and `bb diff` tasks in `userscripts/` (see `userscripts/README.md`) wrap the same FS API when they can reach the tab.
3. Confirm with `(epupp.fs/show "pez/cellsify.cljs")` that the saved text matches the file.

Keep the docstrings and the `(comment ...)` at the bottom current: the RCF is where usage examples live.

## Recording discoveries

The message protocol is alpha and undocumented. Treat it as our API and expect to redo things when Cellsify changes. When you find something new, record it where it belongs:

- Cellsify behaviour, messages, formula language: `references/protocol.md` or `references/formulas.md` in this skill.
- A new name: `dev/vocabulary.md`, through the corpus rule in its header.
- How to call a function: its docstring and the library's RCF.
