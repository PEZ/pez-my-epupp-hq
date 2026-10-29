(ns cellsify-life
  (:require [clojure.walk :as walk]
            [pez.cellsify :as c]))

;; Game of Life as a Cellsify project. The board is a set of live [x y] in a
;; named cell, a timer steps it while `running` is true, and a click on the
;; board toggles a cell. The board is drawn either on one canvas or as a grid of
;; cells. Each recomputed cell costs about 1.3 ms, so the grid gets its values
;; from the board as data and each cell's format reads only its own value. A
;; step then recomputes only the cells that flipped.

(def sheet-id 1)

(defn- toolbar-coord [layer x]
  (c/coord sheet-id layer [[1 1] [x 1]]))

(def step-board
  '(fn [b]
     (let [wrap (fn [v] (inc (mod (dec v) size)))]
       (set (for [[c k] (frequencies (for [[x y] b
                                           dx [-1 0 1]
                                           dy [-1 0 1]
                                           :when (not= 0 dx dy)]
                                       [(wrap (+ x dx)) (wrap (+ y dy))]))
                  :when (or (= k 3) (and (= k 2) (contains? b c)))]
              c)))))

(defn- add-toolbar [project {:keys [board running? size interval]}]
  (-> project
      (c/set-input (c/coord sheet-id :f [[1 1]])
                   (c/formula {:control {:type :grid :rows 1 :columns 6}}))
      (c/set-input (toolbar-coord :v 1) (str running?))
      (c/set-input (toolbar-coord :f 1)
                   (c/formula '{:control {:type :button
                                          :text (if L0 "Pause" "Play")
                                          :on-click [{:update 'L0 :formula not}]}}))
      (c/set-input (toolbar-coord :f 2)
                   (c/formula '{:control {:type :button
                                          :text "Clear"
                                          :on-click [{:set 'board :formula (fn [_] #{})}
                                                     {:set 'generation :formula (fn [_] 0)}]}}))
      (c/set-input (toolbar-coord :v 3) (c/formula board))
      (c/set-input (toolbar-coord :f 3) (c/formula '{:display (str (count L0) " alive")}))
      (c/set-input (toolbar-coord :f 4)
                   (c/formula {:control {:type :timer
                                         :interval interval
                                         :repeat true
                                         :stop '(not running)
                                         :on-tick [{:update ''board :formula step-board}
                                                   {:update ''generation :formula 'inc}]}}))
      (c/set-input (toolbar-coord :v 5) (str size))
      (c/set-input (toolbar-coord :f 5) (c/formula '{:display (str L0 " × " L0)}))
      (c/set-input (toolbar-coord :v 6) "0")
      (c/set-input (toolbar-coord :f 6) (c/formula '{:display (str "generation " L0)}))
      (c/name-cell "running" (toolbar-coord :v 1))
      (c/name-cell "board" (toolbar-coord :v 3))
      (c/name-cell "size" (toolbar-coord :v 5))
      (c/name-cell "generation" (toolbar-coord :v 6))))

(def board-format
  '{:control {:type :canvas
              :width (* PX size)
              :height (* PX size)
              :data (into [{:type :rectangle :x 0 :y 0 :width (* PX size) :height (* PX size)
                            :fill-color "#ffffff"}]
                          (for [[x y] board]
                            {:type :rectangle :x (* PX (dec x)) :y (* PX (dec y)) :width PX :height PX
                             :fill-color "#1e293b"}))
              ;; The canvas gives pointer events {:x :y} in its drawing units. A :set :value
              ;; must be a scalar or input text, so the new board goes in as a formula input.
              :on-pointer-down [{:set 'board
                                 :value (fn [{:keys [x y]}]
                                          (let [c [(inc (int (/ x PX))) (inc (int (/ y PX)))]]
                                            (str "=" (pr-str (if (contains? board c) (disj board c) (conj board c))))))}]}})

(defn- add-board [project {:keys [cell-px]}]
  (c/set-input project
               (c/coord sheet-id :f [[1 2]])
               (c/formula (walk/postwalk-replace {'PX cell-px} board-format))))

(def cells-board-format
  '{:control {:type :grid
              :rows size
              :columns size
              :column-width PX
              :row-height PX
              :column-min-width 0
              :row-min-height 0
              :virtual true
              :lazy true
              :templates [{:data (mapv (fn [y] (mapv (fn [x] (contains? board [x y])) (range 1 (inc size))))
                                       (range 1 (inc size)))
                           :rows-start-at 1}
                          {:type :cell
                           :cells {[:format] '{:display ""
                                               :style {:background-color (if L0 "#1e293b" "#ffffff")}
                                               :on-pointer-down [{:update 'board
                                                                  :formula (fn [b]
                                                                             (let [c [X Y]]
                                                                               (if (contains? b c) (disj b c) (conj b c))))}]}}}]}})

(defn- add-cells-board [project {:keys [cell-px]}]
  (c/set-input project
               (c/coord sheet-id :f [[1 2]])
               (c/formula (walk/postwalk-replace {'PX cell-px} cells-board-format))))

(defn- life-sheet [project-name opts]
  (-> (c/new-project project-name)
      (c/add-sheet {:sheet-id sheet-id :sheet-name "Life" :rows 2 :columns 1})
      (add-toolbar opts)))

(defn life-project
  "Returns a Game of Life project with a `size` by `size` board drawn on a canvas."
  [opts]
  (add-board (life-sheet "game-of-life" opts) opts))

(defn life-cells-project
  "Returns a Game of Life project with a `size` by `size` board of cells."
  [opts]
  (add-cells-board (life-sheet (:project-name opts "game-of-life-cells") opts) opts))

;; Other takes on the cell board, kept for comparison

(def reading-board-cells-format
  ;; Every cell reads board, so every cell recomputes on each step
  (assoc-in cells-board-format [:control :templates]
            '[{:type :cell
               :cells {[:format] '{:style {:background-color (if (contains? board [X Y]) "#1e293b" "#ffffff")}
                                   :on-pointer-down [{:set 'board
                                                      :value (fn [_]
                                                               (str "=" (pr-str (if (contains? board [X Y])
                                                                                  (disj board [X Y])
                                                                                  (conj board [X Y])))))}]}}}]))

(defn life-cells-reading-board-project
  "Returns a Game of Life project whose board cells each read the whole board."
  [{:keys [cell-px] :as opts}]
  (c/set-input (life-sheet (:project-name opts "game-of-life-cells-reading-board") opts)
               (c/coord sheet-id :f [[1 2]])
               (c/formula (walk/postwalk-replace {'PX cell-px} reading-board-cells-format))))

(def own-state-cells-format
  ;; A click flips the cell's own value, so only that cell recomputes
  (assoc-in cells-board-format [:control :templates]
            '[{:type :cell
               :cells {[:format] '{:display ""
                                   :style {:background-color (if L0 "#1e293b" "#ffffff")}
                                   :on-pointer-down [{:update 'L0 :formula not}]}}}]))

;; From a toolbar cell, L0<D1 is the board cell below the toolbar
(def own-state-cell-target '(fn [[x y]] (symbol (str "L0<D1>X" x "Y" y))))

(defn- own-state-board-formula [size]
  (c/formula (list 'set (list 'for ['[y row] (list 'map-indexed 'vector (symbol (str "L0<D1>X1Y1:X" size "Y" size)))
                                    '[x alive] '(map-indexed vector row)
                                    :when 'alive]
                              '[(inc x) (inc y)]))))

(defn- own-state-timer-format [interval]
  (c/formula {:control {:type :timer
                        :interval interval
                        :repeat true
                        :stop '(not running)
                        :on-tick (list 'let ['next (list step-board 'board) 'target own-state-cell-target]
                                       '(conj (vec (concat (for [c (remove board next)] {:set (target c) :value true})
                                                           (for [c (remove next board)] {:set (target c) :value false})))
                                              {:update 'generation :formula inc}))}}))

(def ^:private own-state-clear-format
  (c/formula {:control {:type :button
                        :text "Clear"
                        :on-click (list 'let ['target own-state-cell-target]
                                        '(conj (vec (for [c board] {:set (target c) :value false}))
                                               {:set 'generation :formula (fn [_] 0)}))}}))

(defn life-cells-own-state-project
  "Returns a Game of Life project whose board cells hold their own alive value. The board is read from the cells,
   and each step sets the cells that flip, one action per cell."
  [{:keys [board size interval cell-px] :as opts}]
  (as-> (life-sheet (:project-name opts "game-of-life-cells-own-state") opts) project
    (c/set-input project (toolbar-coord :v 3) (own-state-board-formula size))
    (c/set-input project (toolbar-coord :f 4) (own-state-timer-format interval))
    (c/set-input project (toolbar-coord :f 2) own-state-clear-format)
    (c/set-input project (c/coord sheet-id :f [[1 2]])
                 (c/formula (walk/postwalk-replace {'PX cell-px} own-state-cells-format)))
    (reduce (fn [project [x y]] (c/set-input project (c/coord sheet-id :v [[1 2] [x y]]) "true"))
            project
            board)))

(def glider #{[3 1] [4 2] [2 3] [3 3] [4 3]})

(defn r-pentomino
  "Returns an R-pentomino near the middle of a `size` by `size` board."
  [size]
  (let [m (quot size 2)]
    #{[(inc m) m] [(+ m 2) m] [m (inc m)] [(inc m) (inc m)] [(inc m) (+ m 2)]}))

(comment
  ;; Creates game-of-life in the app's project list, pushes the game there, and saves it
  (c/push-new! (c/add-repl-cells (life-project {:board (into glider (r-pentomino 100))
                                                :running? false
                                                :size 100
                                                :interval 150
                                                :cell-px 7})))
  (c/save! "game-of-life")

  ;; Steps that take longer than the interval make the board stutter. 20 by 20
  ;; steps take about 270 ms, so 400 ms keeps an even pace.
  (c/push-new! (c/add-repl-cells (life-cells-project {:board (into glider (r-pentomino 20))
                                                      :running? false
                                                      :size 20
                                                      :interval 400
                                                      :cell-px 16})))

  ;; Takes saved for comparison. Times are for 20 by 20.
  (def take-opts {:board (into glider (r-pentomino 20)) :running? false :size 20 :interval 400 :cell-px 16})
  ;; Faster on average, but steps longer than 150 ms make it stutter
  (c/push-new! (c/add-repl-cells (life-cells-project (assoc take-opts :interval 150 :project-name "game-of-life-cells-150ms"))))
  ;; About 0.6 generations a second: all 400 cells recompute on every step
  (c/push-new! (c/add-repl-cells (life-cells-reading-board-project (assoc take-opts :interval 150))))
  ;; About 550 ms a step: each :set is its own transaction that recomputes board and the timer
  (c/push-new! (c/add-repl-cells (life-cells-own-state-project (assoc take-opts :interval 150))))

  ;; Reloading the user content frame stops timers left by earlier pushes
  (-> (c/reload-user-content!)
      (.then #(c/push! (c/add-repl-cells (life-project {:board (into glider (r-pentomino 100))
                                                        :running? false
                                                        :size 100
                                                        :interval 150
                                                        :cell-px 7})))))
  (c/look)
  (c/evaluate '[running generation (count board)])
  :rcf)
