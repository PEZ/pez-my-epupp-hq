(ns cellsify-kitchen-sink
  (:require [pez.cellsify :as c]))

;; Bits of pez.cellsify to evaluate one at a time from the comment block below.
;; Its first section gets the user content frame out of a sad face and other
;; stuck states.

(def sheet-id 1)

(defn kitchen-sink-project
  "Returns a small project with a named ref, a formula that reads it, a click counter, a button that asks the
   editor for the time, and the REPL cells."
  []
  (-> (c/new-project "kitchen-sink")
      (c/add-sheet {:sheet-id sheet-id :sheet-name "Sink" :rows 3 :columns 2})
      (c/set-input (c/coord sheet-id :v [[1 1]]) (c/formula '(+ 1 2 3)))
      (c/name-cell "six" (c/coord sheet-id :v [[1 1]]))
      (c/set-input (c/coord sheet-id :v [[2 1]]) (c/formula '(* six 7)))
      (c/set-input (c/coord sheet-id :v [[1 2]]) "0")
      (c/set-input (c/coord sheet-id :f [[1 2]])
                   (c/formula '{:control {:type :button
                                          :text (str "Clicked " L0 " times")
                                          :on-click [{:update 'L0 :formula inc}]}}))
      (c/name-cell "clicks" (c/coord sheet-id :v [[1 2]]))
      (c/set-input (c/coord sheet-id :f [[1 3]])
                   (c/formula '{:control {:type :button
                                          :text (or L0 "Ask the editor")
                                          :on-click [{:type :api-server
                                                      :request [:time]
                                                      :on-response [{:set 'L0
                                                                     :value (fn [reply] (when (string? reply) reply))}]}]}}))
      c/add-repl-cells))

(comment
  ;; Out of a sad face

  ;; What does the user content frame show? Right after a push it may still show the previous project.
  (c/look)
  ;; Does it answer? A crashed or busy frame does not.
  (-> (c/request {:fn-id :request-project-export} nil 2000)
      (.then (constantly :answers))
      (.catch #(.-message %)))
  ;; A sad face, a frozen frame, an error banner, or timers left from earlier: open the current project again.
  ;; It reloads user content, which stops all timers, and loads the saved version. Unsaved changes are lost.
  (c/open-project! (c/current-project-name))
  ;; Reloading user content alone lands on "welcome"
  (c/reload-user-content!)
  ;; When the app itself is stuck, reload the page. The REPL is gone until it connects again, and this
  ;; namespace needs loading again after that. pez.cellsify auto-runs.
  (js/setTimeout #(js/location.reload) 100)

  ;; The current project

  (c/current-project-name)
  ;; Switching projects in the app leaves the old project's timers running. open-project! reloads first.
  (c/open-project! "game-of-life")
  ;; evaluate needs the REPL cells. The project's own timers then run twice until it is saved and opened again.
  (c/add-repl-cells!)
  (c/evaluate '(+ 1 2 3))

  ;; The kitchen sink project, pushed after a reload so that no timers are left from earlier
  (-> (c/reload-user-content!)
      (.then #(c/push! (kitchen-sink-project))))

  ;; Look and pull

  (-> (c/pull) (.then #(-> % :project/meta :project)))
  (-> (c/pull) (.then #(update-vals (:project/inputs %) c/input-form)))

  ;; Evaluate inside Cellsify. The open project needs the REPL cells, and the kitchen sink has them.

  (c/evaluate '(* six 7))
  (c/evaluate '{:six six :clicks clicks})
  (c/evaluate '(map inc (range 5)))
  ;; Errors reject with Cellsify's message
  (-> (c/evaluate 'no-such-name)
      (.catch #(.-message %)))

  ;; Change the open project: pull it, change the data, reload, and push it back

  (-> (c/pull)
      (.then (fn [project]
               (-> (c/reload-user-content!)
                   (.then #(c/push! (c/set-input project (c/coord sheet-id :v [[1 1]]) (c/formula '(+ 10 20 30)))))))))

  ;; Answer the Ask the editor button, then click it in Cellsify

  (c/serve! (fn [[what]] (case what :time (.toLocaleTimeString (js/Date.)))))

  ;; Save into the app's project list. Each push-new! adds another entry named kitchen-sink.

  (c/push-new! (kitchen-sink-project))
  (c/save! "kitchen-sink")

  ;; Export text and messages

  (c/export-text (kitchen-sink-project))
  (= (kitchen-sink-project) (c/parse-export (c/export-text (kitchen-sink-project))))
  (c/switch-sheet! sheet-id)
  ;; The REPL cells' timer sends a :local-server-request every 100 ms
  (c/next-message (constantly true) 5000)
  @c/!wire
  :rcf)
