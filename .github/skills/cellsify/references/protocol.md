# Messages, export text, and the user content frame

How `pez.cellsify` talks to Cellsify, and how the user content frame behaves. Reverse engineered; Cellsify does not document it. Read this before changing the wire, the export text code, `reload-user-content!`, or saving.

## The frames

- The app: `https://cellsify.com/app/`. Menus and project navigation. All Epupp injection happens in this top frame.
- The user content frame: `https://cellsify-usercontent.com/xA9b4Zo03yX89e/cells-user-content.html`. Grid, inspector, and the SCI evaluator for formulas.
- `user-content-window` reads `contentWindow` through the `HTMLIFrameElement` prototype getter. Compare message sources with `identical?`; `=` throws on a cross-origin window and the message is silently dropped.
- The user content frame's JavaScript bundle can be fetched with curl. The app's bundle needs the browser's login, so fetch it from the REPL.

## Message text

Both directions use the same message text: the printed message, the correlation id, and the extra, one per line.

```
{:fn-id :import-project}
900017
<export text>
```

- A fire-and-forget message leaves the correlation id empty.
- A reply carries the request's correlation id. The extra is the raw payload text.
- `pez.cellsify` numbers its requests from 900000 up, clear of the app's own counter.

Messages seen from the app to the user content frame:

| `:fn-id` | What it does |
|----------|--------------|
| `:import-project` | Replaces the open project. The extra is export text. |
| `:request-project-export` | Replies `:request-project-export-response` with export text in the extra. |
| `:switch-to-sheet-by-key` | `{:sheet-id 1 :keys-pressed #{}}` makes that sheet active. |
| `:save-project` | Sent when the app saves. The user content frame answers with `:save-project-string`, which `save!` waits for. |
| `:create-new-project` | `{:project-id ... :project-name ...}` starts a new project. The app makes up the id. |
| `:load-project`, `:eval-all-cells` | Seen in the app's traffic; not used by the library yet. |
| `:local-server-request-response` | The answer to a `:local-server-request`: `{:ok value}` or `{:err message}`. |

Messages seen from the user content frame to the app:

| `:fn-id` | When |
|----------|------|
| `:sheets-updated` | The frame sends it after it starts. `reload-user-content!` waits for the first one after a reload. |
| `:request-save-project` | Asks the app to save. |
| `:local-server-request` | An `:api-server` action fired. `:request` holds the action's request value. The app has no handler of its own; `pez.cellsify` answers REPL cell requests itself and passes the rest to the `serve!` handler. |

## Export text

```
cellsify
[0 2 1]<record terminator>
{...project meta...}<record terminator>
[[[1 1]] :v 1]
=(+ 1 2 3)<record terminator>
...
```

- The record terminator is `"\n\n\u001e"`.
- The first record is the header with the project version, the second the project meta, then one record per input: the coord on the first line, the input after it.
- A coord is `[path layer sheet-id]`. Some exports carry a fourth element, a state key; `export-text` sorts by it too.
- Every project has the var sheet, sheet 0, a 10 by 10 grid that Cellsify keeps hidden. `new-project` includes it.

## The app's projects

- The project list has one card per saved project. The current project is the expanded card, the one that lists its sheets.
- The app saves only when asked: the save button (the floppy disk in the footer), Cmd+S, Project > Save, a rename, or `:request-save-project` from the user content frame. It sends `:save-project`, stores the reply under the current project's id in its storage, and moves that project to the top of the project list.
- After every save the app shows a "Be aware" notice about browser storage (modal `:warn-on-save`). `save!` closes it.
- At page load and after a reload of user content, the app loads "welcome" into the user content frame and makes it the current project, whichever project was current before. Saving a draft creates a new project every time.
- New Project opens a dialog with an input whose placeholder is "Project Name" and the buttons Create and Cancel. Only a blank name is rejected; a duplicate name gets its own entry. `create-project!` drives this dialog.
- Opening a project from the project list asks to switch projects and lose any unsaved data; Load opens the saved version from the app's storage. About a second after Load the app sends `:load-project`, and the user content frame answers with `:sheets-updated`. `open-project!` drives this after reloading user content.
- A project renamed in the app keeps its old name inside: the card says "CSV", the project's meta says "csv-flexible". Wait for messages, not for the name, when opening one. `save!` compares the two names, so it refuses to save a renamed project.
- The welcome page lists Import Project as a paid-subscription feature. `push!` uses the same `:import-project` message.
- At every page load the app shows its Terms and Conditions and waits for "Agree and continue" before it shows the project list or the user content frame. It keeps the agreement only in memory. Leave agreeing to PEZ.
- Project > Delete has no action behind it; Cellsify can't delete projects yet. The app stores saved projects in IndexedDB `user-data`, store `keyvaluepairs`: the key `projects` holds the project list as EDN, `[{:name ... :id #uuid ...} ...]`, and each project sits under its id. The same store holds `system-settings`, with PEZ's API key; never read it. The project list also shows Cellsify's example projects, such as CSV, and the "welcome" loaded after a reload; those are not in the store. `delete-projects!` in `live-tampers/cellsify_playground.cljs` deletes saved projects, then reloads the page, because the app keeps the project list in memory and writes it back when it saves.

## How the user content frame behaves

- **Timers survive an import and a Load.** They keep ticking against the new project, so switching projects in the app leaves the old project's timers running, and every push without a reload adds another set. The REPL timer shows it: one sends 10 requests a second, and the count goes up 10 with each push. Reloading the frame stops them all.
- **The app loads its project late after a reload**, up to about 11 seconds, and overwrites anything imported meanwhile. The frame starts with an empty project named "New Project"; `reload-user-content!` polls `pull` until the name is something else.
- **Until the new document loads, the old frame still answers messages** and sends `:sheets-updated`. `reload-user-content!` waits for the iframe's `load` event before it polls.
- **Importing directly leaves the app's project navigation out of sync** with what the frame shows.
- **Every formula that recomputes costs about 1.3 ms**, however little it does. A grid whose cells all read a changing value recomputes every cell: a 20 by 20 Game of Life board that reads `board` in each cell manages under one step a second.
- **Cells whose inputs did not change are skipped.** Give a grid its values with a `:data` template and let each cell's format read only `L0`; a step then recomputes only the cells that flipped. Applying changed `:data` still costs, so such a board steps every 200 to 300 ms at 20 by 20, and a timer faster than that makes it stutter.
- **Each action is its own transaction.** Setting 20 cells with 20 `:set` actions recomputes everything that depends on them 20 times. Prefer one action that writes one value.
- **A nested grid inside a template cell is rebuilt whenever that cell recomputes**, which costs more than it saves.
- **One canvas control is cheap**: a 20 by 20 Life on a canvas steps every 50 ms, and 100 by 100 keeps up with a 150 ms timer.
- **Actions only fire from events**: clicks, pointer events, and timer ticks. Nothing outside the frame can click inside it.
- **A crash or a stuck frame** recovers with `reload-user-content!`. A crashed frame shows Chrome's sad face over the whole grid and answers no messages, so `pull` times out.
- **A screenshot right after `push!`** can still show the previous project, because the frame has not drawn the new one yet.
