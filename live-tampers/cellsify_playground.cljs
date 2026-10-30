(ns cellsify-playground
  (:require [pez.cellsify :as c]))

;; The pez.cellsify API tried on the app's current project. Evaluate the forms in
;; the comment block one at a time.

(comment
  ;; Which project is this?

  (c/current-project-name)
  ;; The name inside the project can differ, when the project was renamed in the app
  (-> (c/pull) (.then #(-> % :project/meta :project)))
  ;; Right after a push it may still show the previous project
  (c/look)

  ;; Open a project, or get out of trouble

  ;; Opens a project from the project list. It reloads user content first, so no timers from the project before keep
  ;; running. Switching projects in the app leaves them running.
  (c/open-project! "game-of-life")
  ;; A sad face, a frozen frame, an error banner, or stuck timers: open the current project again. Unsaved changes
  ;; are lost.
  (c/open-project! (c/current-project-name))
  ;; Does the user content frame answer? A crashed or busy one does not.
  (-> (c/request {:fn-id :request-project-export} nil 2000)
      (.then (constantly :answers))
      (.catch #(.-message %)))
  ;; When the app itself is stuck, reload the page. The REPL is gone until it connects again, and this namespace
  ;; needs loading again after that. pez.cellsify auto-runs.
  (js/setTimeout #(js/location.reload) 100)

  ;; Evaluate inside the current project

  ;; evaluate needs the REPL cells. Adding them pushes the project back, and its own timers then run twice until it
  ;; is saved and opened again.
  (c/add-repl-cells!)
  (c/evaluate '(+ 1 2 3))
  ;; Named refs work in the form
  (-> (c/pull) (.then #(-> % :project/meta :named-refs :by-name keys sort)))
  ;; Errors reject with Cellsify's message
  (-> (c/evaluate 'no-such-name)
      (.catch #(.-message %)))

  ;; Read the project as data

  (-> (c/pull) (.then #(->> % :project/meta :sheets-info :sheets vals (map :name))))
  (-> (c/pull) (.then #(:project/inputs %)))
  ;; input-form reads a formula input as data. Formulas that splice values into templates with ~ do not read.
  (-> (c/pull) (.then #(update-vals (:project/inputs %) (fn [input] (try (c/input-form input) (catch :default _ input))))))
  ;; The value layer of cell 1,1 in sheet 1
  (-> (c/pull) (.then #(get (:project/inputs %) (c/coord 1 :v [[1 1]]))))

  ;; Change the current project

  ;; Pull, change the data, push it back. The app's current project stays, and the project's own timers run twice
  ;; until it is saved and opened again.
  (-> (c/pull)
      (.then #(c/push! (c/set-input % (c/coord 1 :v [[1 1]]) "hello"))))
  ;; Saves into the app's current project. A project renamed in the app is refused; save it with the app's button.
  (c/save! (c/current-project-name))

  ;; Answer :api-server actions in the project's cells

  (c/serve! (fn [request] {:echo request}))

  ;; Export text and messages

  (-> (c/pull) (.then c/export-text))
  (-> (c/pull) (.then #(= % (c/parse-export (c/export-text %)))))
  (c/switch-sheet! 1)
  ;; With the REPL cells running, a :local-server-request comes every 100 ms
  (c/next-message (constantly true) 5000)
  @c/!wire
  :rcf)
