(ns cellsify-playground
  (:require [pez.cellsify :as c]))

;; The pez.cellsify API tried on the app's current project. Evaluate the forms in
;; the comment block one at a time.

;; Cellsify can't delete projects yet; Project > Delete does nothing. The app
;; keeps saved projects in the browser's IndexedDB: the project list under the key
;; "projects", and each project under its id. Deleting writes only those keys.
;; The same store holds "system-settings" with secrets, which nothing here reads.

(defn- store-request
  "Resolves with the result of the request that `(f store)` returns, run in a transaction of `mode` on the app's
   store, once the transaction completes."
  [mode f]
  (js/Promise.
   (fn [resolve reject]
     (let [open (.open js/indexedDB "user-data")]
       (set! (.-onerror open) #(reject (.-error open)))
       (set! (.-onsuccess open)
             (fn []
               (let [db (.-result open)
                     tx (.transaction db "keyvaluepairs" mode)
                     request (f (.objectStore tx "keyvaluepairs"))]
                 (set! (.-oncomplete tx) #(do (.close db) (resolve (.-result request))))
                 (set! (.-onabort tx) #(do (.close db) (reject (.-error tx)))))))))))

(defn saved-projects
  "Returns a promise of the projects saved in this browser, {:name :id} in the project list's order. Cellsify's
   example projects are not saved there."
  []
  (.then (store-request "readonly" #(.get % "projects"))
         #(if % (c/read-edn %) [])))

(defn ^:async delete-projects!
  "Deletes the saved projects with `ids` from the app's storage, then reloads the page so that the app can't write
   its old project list back. Resolves with the deleted projects."
  [ids]
  (let [projects (await (saved-projects))
        doomed? (comp (set (map str ids)) str :id)
        deleted (filterv doomed? projects)]
    (when-not (= (count (set ids)) (count deleted))
      (throw (js/Error. (str "Not deleting: only " (count deleted) " of " (count (set ids)) " ids are saved projects"))))
    (await (store-request "readwrite"
                          (fn [store]
                            (doseq [{:keys [id]} deleted]
                              (.delete store (str id)))
                            (.put store (pr-str (filterv (complement doomed?) projects)) "projects"))))
    (js/setTimeout #(js/location.reload) 500)
    deleted))

(defn playground-project
  "Returns a small project with a named ref, a formula that reads it, a click counter, a button that asks the
   editor for the time, and the REPL cells."
  []
  (-> (c/new-project "playground")
      (c/add-sheet {:sheet-id 1 :sheet-name "Playground" :rows 3 :columns 2})
      (c/set-input (c/coord 1 :v [[1 1]]) (c/formula '(+ 1 2 3)))
      (c/name-cell "six" (c/coord 1 :v [[1 1]]))
      (c/set-input (c/coord 1 :v [[2 1]]) (c/formula '(* six 7)))
      (c/set-input (c/coord 1 :v [[1 2]]) "0")
      (c/set-input (c/coord 1 :f [[1 2]])
                   (c/formula '{:control {:type :button
                                          :text (str "Clicked " L0 " times")
                                          :on-click [{:update 'L0 :formula inc}]}}))
      (c/name-cell "clicks" (c/coord 1 :v [[1 2]]))
      (c/set-input (c/coord 1 :f [[1 3]])
                   (c/formula '{:control {:type :button
                                          :text (or L0 "Ask the editor")
                                          :on-click [{:type :api-server
                                                      :request [:time]
                                                      :on-response [{:set 'L0
                                                                     :value (fn [reply] (when (string? reply) reply))}]}]}}))
      c/add-repl-cells))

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

  ;; A project built as data

  ;; Pushed after a reload, so that no timers are left from earlier. The app's current project stays "welcome".
  (-> (c/reload-user-content!)
      (.then #(c/push! (playground-project))))
  ;; Or with its own entry in the project list. Each push-new! adds another entry named playground.
  (c/push-new! (playground-project))
  (c/evaluate '(* six 7))
  ;; Answers its Ask the editor button. Click the button in Cellsify after this.
  (c/serve! (fn [[what]] (case what :time (.toLocaleTimeString (js/Date.)))))
  (= (playground-project) (c/parse-export (c/export-text (playground-project))))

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

  ;; Delete saved projects

  (saved-projects)
  ;; Pick the ones to delete by id; several can share a name. The page reloads afterwards, and the REPL with it.
  ;; After every page load the app asks you to agree to its terms before it shows anything.
  (-> (saved-projects)
      (.then #(->> % (filter (comp #{"push-new-test"} :name)) (map :id) delete-projects!)))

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
