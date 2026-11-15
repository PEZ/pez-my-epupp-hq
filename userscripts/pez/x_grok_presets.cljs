;; @CodeScene(disable:"Lines of Code in a Single File")
{:epupp/script-name "pez/x_grok_presets.cljs"
 :epupp/auto-run-match ["https://x.com/*"]
 :epupp/description "Click a post's Grok button for a menu of your own Grok instructions. Configure… edits them."
 :epupp/run-at "document-idle"
 :epupp/inject ["scittle://replicant.js"
                "epupp://epupp/storage.cljs"]}

(ns pez.x-grok-presets
  (:require [clojure.string :as string]
            [clojure.walk :as walk]
            [epupp.storage :as storage]
            [replicant.dom :as r]))

(def presets-key :pez.x-grok-presets/presets)
(def prompt-key :pez.x-grok-presets/prompt)

(def root-id "pez-x-grok-presets")
(def style-id "pez-x-grok-presets-style")
(def menu-id "pez-x-grok-presets-menu")
(def dialog-id "pez-x-grok-presets-dialog")
(def prompt-id "pez-x-grok-presets-prompt")

(def grok-icon-path
  "The start of the path in X's Grok icon, the same in every UI language."
  "M12.745 20.54")

(def preset-source
  "The `source` X gets when a preset opens Grok. X's own post sources make Grok cache its answer per post."
  "x_grok_presets")

(defonce !state (atom {:grok/presets []
                       :grok/prompt ""
                       :grok/post nil
                       :grok/menu-open? false
                       :grok/draft nil}))

;; Posts and Grok

(defn react-fiber [el]
  (some->> (js/Object.keys el)
           (some #(when (.startsWith % "__reactFiber") %))
           (aget el)))

(defn post-component
  "Returns the React component of the post `el` is in, the one holding X's `_openGrok`."
  [el]
  (->> (iterate #(.-return %) (react-fiber el))
       (take-while some?)
       (some (fn [fiber]
               (let [node (.-stateNode fiber)]
                 (when (and node (fn? (.-_openGrok node)))
                   node))))))

(defn grok-button
  "Returns the post's Grok button that `target` is in, or nil."
  [target]
  (when-let [button (some-> target (.closest "article button"))]
    (when (.querySelector button (str "path[d^='" grok-icon-path "']"))
      button)))

(defn post-from-button
  "Returns the post a Grok button belongs to, or nil when X's post component isn't found."
  [button]
  (when-let [component (post-component button)]
    (let [tweet (.. component -props -tweet)]
      {:post/url (str "https://x.com" (.-permalink tweet))
       :post/id (.-id_str tweet)
       :post/focal? (boolean (.. component -props -isFocal))
       :post/button button
       :post/component component})))

(defn grok-request
  "Returns what X's `_openGrok` takes: the post's link alone, or a preset's text before it."
  [{:post/keys [url id focal?]} preset]
  (if preset
    {:text (str (string/trim (:preset/text preset)) "\n\n" url)
     :analysisEntityId id
     :autoSubmit true
     :source preset-source}
    {:text url
     :analysisEntityId id
     :autoSubmit true
     :source (if focal? "post_analysis_details_page" "post_analysis_timeline")
     :promptMetadata {:promptSource "GROK_ANALYZE"
                      :action "INPUT"
                      :properties {:element "BUTTON"}}}))

;; Presets

(defn move [v i delta]
  (let [j (+ i delta)]
    (if (< -1 j (count v))
      (assoc v i (v j) j (v i))
      v)))

(defn remove-at [v i]
  (into (subvec v 0 i) (subvec v (inc i))))

(defn cleaned-presets
  "Drops presets without text, trims the rest, and names unnamed ones from their text."
  [presets]
  (->> presets
       (map #(-> % (update :preset/name string/trim) (update :preset/text string/trim)))
       (remove #(string/blank? (:preset/text %)))
       (mapv (fn [{:preset/keys [text] preset-name :preset/name :as preset}]
               (cond-> preset
                 (string/blank? preset-name)
                 (assoc :preset/name (let [words (string/join " " (take 5 (string/split text #"\s+")))]
                                       (if (< (count words) (count text)) (str words "…") words))))))))

;; Enrichment

(defn js-get-in [obj path]
  (reduce (fn [acc k] (when (some? acc) (unchecked-get acc k)))
          obj path))

(defn enrich-action
  "Replaces `:event/js` with the DOM event and `:event/<path>` with that event property."
  [{:replicant/keys [js-event]} action]
  (walk/postwalk
   (fn [x]
     (cond
       (= :event/js x) js-event
       (and (keyword? x) (= "event" (namespace x))) (js-get-in js-event (string/split (name x) #"\."))
       :else x))
   action))

;; Actions

(def menu-focus-keys
  {"ArrowDown" :next
   "ArrowUp" :prev
   "Home" :first
   "End" :last})

(defn menu-focus-target
  "Where `k` moves focus in the menu. Keys in the prompt textarea are the prompt's own."
  [k tag]
  (when-not (= "TEXTAREA" tag)
    (menu-focus-keys k)))

(defn prompt-key-decision
  "What a key does in the prompt textarea: Enter asks Grok, Shift+Enter is a new line, and the arrows leave it from its start and end."
  [{:keys [k shift? composing? start end length]}]
  (cond
    (and (= "Enter" k) (not shift?) (not composing?)) :ask
    (and (= "ArrowDown" k) (= end length)) :next
    (and (= "ArrowUp" k) (zero? start)) :prev))

(defn script-action
  "Installs and uninstalls the Grok menu, and loads the presets and the last prompt. Removing the menu closes it without a toggle event, so both say it is closed."
  [state _uf-data [op & args]]
  (case op
    :db/ax.assoc
    {:uf/db (apply assoc state args)}

    :script/ax.install
    (let [db (assoc state :grok/menu-open? false)]
      {:uf/db db
       :uf/fxs [[:script/fx.unmount root-id style-id]
                [:script/fx.mount root-id style-id]
                [:script/fx.render root-id db]]
       :uf/dxs [[:storage/ax.load]]})

    :script/ax.uninstall
    {:uf/db (assoc state :grok/menu-open? false)
     :uf/fxs [[:script/fx.unmount root-id style-id]]}

    :storage/ax.load
    {:uf/fxs [[:uf/await :storage/fx.load {:grok/presets presets-key
                                            :grok/prompt prompt-key}]]
     :uf/dxs [[:storage/ax.loaded :uf/prev-result]]}

    :storage/ax.loaded
    (let [[stored] args]
      {:uf/db (merge state (into {} (filter (comp some? val)) stored))})

    :uf/unhandled-ax))

(defn menu-action
  "Opens, closes, and moves around in the Grok menu."
  [state _uf-data [op & args]]
  (case op
    :menu/ax.toggle
    (let [[{:post/keys [button] :as post}] args
          {:grok/keys [menu-open?] current :grok/post} state]
      (if (and menu-open?
               (= button (:post/button current)))
        {:uf/fxs [[:menu/fx.hide menu-id]]}
        {:uf/db (assoc state :grok/post post)
         :uf/fxs [[:menu/fx.hide menu-id]
                  [:dom/fx.clear-style prompt-id]
                  [:menu/fx.show menu-id button]
                  [:dom/fx.select prompt-id]]}))

    :menu/ax.dismiss
    (let [[refocus?] args]
      {:uf/fxs (cond-> [[:menu/fx.hide menu-id]]
                 refocus? (conj [:dom/fx.focus (get-in state [:grok/post :post/button])]))})

    :menu/ax.toggled
    (let [[new-state] args]
      {:uf/db (assoc state :grok/menu-open? (= "open" new-state))})

    :menu/ax.keydown
    (let [[k tag js-event] args]
      (when-let [target (menu-focus-target k tag)]
        {:uf/fxs [[:dom/fx.prevent-default js-event]
                  [:menu/fx.focus menu-id target]]}))

    :prompt/ax.keydown
    (let [[key-info js-event] args
          decision (prompt-key-decision key-info)]
      (case decision
        nil nil
        :ask {:uf/fxs [[:dom/fx.prevent-default js-event]]
              :uf/dxs [[:grok/ax.ask-prompt]]}
        {:uf/fxs [[:dom/fx.prevent-default js-event]
                  [:menu/fx.focus menu-id decision]]}))

    :uf/unhandled-ax))

(defn grok-action
  "Asks Grok about the post, with a preset, the custom prompt, or X's standard instructions."
  [state _uf-data [op & args]]
  (case op
    :grok/ax.ask
    (let [[preset] args
          {:grok/keys [post]} state]
      {:uf/fxs [[:menu/fx.hide menu-id]
                [:grok/fx.open (:post/component post) (grok-request post preset)]]})

    :grok/ax.ask-prompt
    (let [{:grok/keys [prompt]} state
          preset (when-not (string/blank? prompt)
                   {:preset/text prompt})]
      {:uf/fxs (cond-> [] preset (conj [:storage/fx.save prompt-key prompt]))
       :uf/dxs [[:grok/ax.ask preset]]})

    :uf/unhandled-ax))

(defn config-action
  "Edits the presets in the Configure dialog, and saves them."
  [state {:uf/keys [uuid]} [op & args]]
  (case op
    :config/ax.open
    {:uf/db (assoc state :grok/draft (:grok/presets state))
     :uf/fxs [[:menu/fx.hide menu-id]
              [:dialog/fx.show-modal dialog-id]]}

    :config/ax.set
    (let [[i k v] args]
      {:uf/db (assoc-in state [:grok/draft i k] v)})

    :config/ax.move
    (let [[i delta] args]
      {:uf/db (update state :grok/draft move i delta)})

    :config/ax.remove
    (let [[i] args]
      {:uf/db (update state :grok/draft remove-at i)})

    :config/ax.add
    {:uf/db (update state :grok/draft conj {:preset/id uuid
                                            :preset/name ""
                                            :preset/text ""})}

    :config/ax.cancel
    {:uf/fxs [[:dialog/fx.close dialog-id]]}

    :config/ax.save
    (let [presets (cleaned-presets (:grok/draft state))]
      {:uf/db (assoc state :grok/presets presets)
       :uf/fxs [[:storage/fx.save presets-key presets]]})

    :uf/unhandled-ax))

(defn handle-action
  "Returns what the action does to `state`: `:uf/db`, `:uf/fxs`, and `:uf/dxs`."
  [state uf-data [op :as action]]
  (let [handle (case (namespace op)
                 ("menu" "prompt") menu-action
                 "grok" grok-action
                 "config" config-action
                 script-action)]
    (handle state uf-data action)))

(defn handle-actions [state uf-data actions]
  (reduce
   (fn [{:uf/keys [db] :as acc} action]
     (let [result (handle-action db uf-data (enrich-action (:uf/replicant-data uf-data) action))
           _ (when (= :uf/unhandled-ax result)
               (js/console.warn "x-grok-presets: unhandled action" (pr-str action)))
           {:uf/keys [db fxs dxs]} (when (map? result) result)]
       (cond-> acc
         db (assoc :uf/db db)
         (seq fxs) (update :uf/fxs into fxs)
         (seq dxs) (update :uf/dxs into dxs))))
   {:uf/db state :uf/fxs [] :uf/dxs []}
   (remove nil? actions)))

;; Views

(def grok-icon
  [:svg {:viewBox "0 0 33 32" :aria-hidden "true"}
   [:path {:d "M12.745 20.54l10.97-8.19c.539-.4 1.307-.244 1.564.38 1.349 3.288.746 7.241-1.938 9.955-2.683 2.714-6.417 3.31-9.83 1.954l-3.728 1.745c5.347 3.697 11.84 2.782 15.898-1.324 3.219-3.255 4.216-7.692 3.284-11.693l.008.009c-1.351-5.878.332-8.227 3.782-13.031L33 0l-4.54 4.59v-.014L12.743 20.544m-2.263 1.987c-3.837-3.707-3.175-9.446.1-12.755 2.42-2.449 6.388-3.448 9.852-1.979l3.72-1.737c-.67-.49-1.53-1.017-2.515-1.387-4.455-1.854-9.789-.931-13.41 2.728-3.483 3.523-4.579 8.94-2.697 13.561 1.405 3.454-.899 5.898-3.22 8.364C1.49 30.2.666 31.074 0 32l10.478-9.466"}]])

(def gear-icon
  [:svg {:viewBox "0 0 24 24" :aria-hidden "true"}
   [:path {:d "M10.54 1.75h2.92l1.57 2.36c.11.17.32.25.53.21l2.53-.59 2.17 2.17-.58 2.54c-.05.2.04.41.21.53l2.36 1.57v2.92l-2.36 1.57c-.17.12-.26.33-.21.53l.58 2.54-2.17 2.17-2.53-.59c-.21-.04-.42.04-.53.21l-1.57 2.36h-2.92l-1.58-2.36c-.11-.17-.32-.25-.52-.21l-2.54.59-2.17-2.17.58-2.54c.05-.2-.03-.41-.21-.53l-2.35-1.57v-2.92L4.1 8.97c.18-.12.26-.33.21-.53L3.73 5.9 5.9 3.73l2.54.59c.2.04.41-.04.52-.21l1.58-2.36zm1.07 2l-.98 1.47C10.05 6.08 9 6.5 7.99 6.27l-1.46-.34-.6.6.33 1.46c.24 1.01-.18 2.07-1.05 2.64l-1.46.98v.78l1.46.98c.87.57 1.29 1.63 1.05 2.64l-.33 1.46.6.6 1.46-.34c1.01-.23 2.06.19 2.64 1.05l.98 1.47h.78l.97-1.47c.58-.86 1.63-1.28 2.65-1.05l1.45.34.61-.6-.34-1.46c-.23-1.01.18-2.07 1.05-2.64l1.47-.98v-.78l-1.47-.98c-.87-.57-1.28-1.63-1.05-2.64l.34-1.46-.61-.6-1.45.34c-1.02.23-2.07-.19-2.65-1.05l-.97-1.47h-.78zM12 10.5c-.83 0-1.5.67-1.5 1.5s.67 1.5 1.5 1.5c.82 0 1.5-.67 1.5-1.5s-.68-1.5-1.5-1.5zM8.5 12c0-1.93 1.56-3.5 3.5-3.5 1.93 0 3.5 1.57 3.5 3.5s-1.57 3.5-3.5 3.5c-1.94 0-3.5-1.57-3.5-3.5z"}]])

(defn menu-item [{:keys [label title icon actions]}]
  [:button {:type "button"
            :role "menuitem"
            :title title
            :on {:click actions}}
   (or icon [:span.dot])
   [:span.label label]])

(defn menu-view [{:grok/keys [presets prompt]}]
  [:div {:id menu-id
         :popover "manual"
         :role "menu"
         :aria-label "Ask Grok about this post"
         :on {:keydown [[:menu/ax.keydown :event/key :event/target.tagName :event/js]]
              :toggle [[:menu/ax.toggled :event/newState]]}}
   [:div.prompt
    [:textarea {:id prompt-id
                :rows 1
                :value prompt
                :placeholder "Ask Grok about this post…"
                :aria-label "Custom prompt"
                :on {:input [[:db/ax.assoc :grok/prompt :event/target.value]]
                     :keydown [[:prompt/ax.keydown {:k :event/key
                                                    :shift? :event/shiftKey
                                                    :composing? :event/isComposing
                                                    :start :event/target.selectionStart
                                                    :end :event/target.selectionEnd
                                                    :length :event/target.value.length}
                                :event/js]]}}]]
   [:hr]
   (menu-item {:label "Standard instructions"
               :title "What X's Grok button does: Grok explains the post"
               :icon grok-icon
               :actions [[:grok/ax.ask nil]]})
   (when (seq presets)
     [:hr])
   (for [{:preset/keys [id text] preset-name :preset/name :as preset} presets]
     [:div.item {:replicant/key id}
      (menu-item {:label preset-name
                  :title text
                  :actions [[:grok/ax.ask preset]]})])
   [:hr]
   (menu-item {:label "Configure…"
               :icon gear-icon
               :actions [[:config/ax.open]]})])

(defn preset-editor [i n {:preset/keys [id text] preset-name :preset/name}]
  [:li {:replicant/key id}
   [:div.row
    [:input {:type "text"
             :value preset-name
             :placeholder "Name"
             :aria-label "Name"
             :on {:input [[:config/ax.set i :preset/name :event/target.value]]}}]
    [:button.icon {:type "button" :title "Move up" :aria-label "Move up"
                   :disabled (zero? i)
                   :on {:click [[:config/ax.move i -1]]}}
     "↑"]
    [:button.icon {:type "button" :title "Move down" :aria-label "Move down"
                   :disabled (= i (dec n))
                   :on {:click [[:config/ax.move i 1]]}}
     "↓"]
    [:button.icon.danger {:type "button" :title "Remove" :aria-label "Remove"
                          :on {:click [[:config/ax.remove i]]}}
     "✕"]]
   [:textarea {:value text
               :placeholder "Instructions for Grok. The post's link goes after them."
               :aria-label "Instructions"
               :on {:input [[:config/ax.set i :preset/text :event/target.value]]}}]])

(defn dialog-view [{:grok/keys [draft]}]
  [:dialog {:id dialog-id
            :closedby "any"
            :aria-labelledby (str dialog-id "-title")}
   [:form {:method "dialog"
           :on {:submit [[:config/ax.save]]}}
    [:header
     [:h2 {:id (str dialog-id "-title")} "Grok instructions"]
     [:p "Each one goes before the post's link when you pick it in the Grok menu."]]
    [:ol
     (map-indexed (fn [i preset] (preset-editor i (count draft) preset)) draft)]
    [:button.add {:type "button"
                  :on {:click [[:config/ax.add]]}}
     "+ Add instructions"]
    [:footer
     [:span.grow]
     [:button.secondary {:type "button" :commandfor dialog-id :command "close"}
      "Cancel"]
     [:button.primary {:type "submit"} "Save"]]]])

(defn view [state]
  [:div
   (menu-view state)
   (dialog-view state)])

;; Styles

(def css "
@scope (#pez-x-grok-presets) {
  :scope {
    --paper: var(--x-bg-primary);
    --ink: var(--x-fg-primary);
    --accent: var(--x-fg-brand);
    --line: var(--x-border-normal);
    --hover: var(--x-hover-subtle);
    --quiet: var(--x-fg-secondary);
    --shadow: light-dark(rgb(101 119 134 / 0.2), rgb(255 255 255 / 0.2));
    --shadow-near: light-dark(rgb(101 119 134 / 0.15), rgb(255 255 255 / 0.15));
    font-family: var(--x-font-sans);
    interpolate-size: allow-keywords;
  }

  #pez-x-grok-presets-menu, dialog {
    color: var(--ink);
    background: var(--paper);
    border: none;
    box-shadow: 0 0 15px var(--shadow), 0 0 3px 1px var(--shadow-near);
    font: inherit;
  }

  #pez-x-grok-presets-menu {
    inset: auto;
    margin: 4px 0;
    position-area: block-end span-inline-start;
    position-try-fallbacks: flip-block, flip-inline, flip-block flip-inline;
    min-inline-size: 260px;
    max-inline-size: min(380px, 100vw - 32px);
    max-block-size: min(480px, 100dvh - 32px);
    overflow-y: auto;
    padding: 4px 0;
    border-radius: 12px;
    opacity: 1;
    transform: none;
    transition: opacity 120ms ease-out, transform 120ms ease-out,
                overlay 120ms allow-discrete, display 120ms allow-discrete;

    @starting-style {
      &:popover-open {
        opacity: 0;
        transform: translateY(-4px) scale(0.98);
      }
    }

    &:not(:popover-open) {
      opacity: 0;
    }

    hr {
      margin: 4px 0;
      border: none;
      border-block-start: 1px solid var(--line);
    }

    .prompt {
      padding: 8px 12px 4px;
      contain: inline-size;

      textarea {
        display: block;
        min-block-size: auto;
      }
    }

    [role=menuitem] {
      display: flex;
      align-items: center;
      gap: 12px;
      inline-size: 100%;
      padding: 12px 16px;
      border: none;
      background: none;
      color: inherit;
      font: inherit;
      font-size: 15px;
      font-weight: 700;
      line-height: 20px;
      text-align: start;
      cursor: pointer;
      outline: none;

      &:hover, &:focus-visible {
        background: var(--hover);
      }
      &:focus-visible {
        box-shadow: inset 0 0 0 2px var(--accent);
      }

      svg {
        flex: none;
        inline-size: 18px;
        block-size: 18px;
        fill: currentColor;
      }
      .dot {
        flex: none;
        inline-size: 18px;
        display: grid;
        place-items: center;

        &::before {
          content: '';
          inline-size: 6px;
          block-size: 6px;
          border-radius: 50%;
          background: var(--accent);
        }
      }
      .label {
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
    }
  }

  dialog {
    inline-size: min(600px, 100vw - 32px);
    max-block-size: min(86dvh, 900px);
    margin: auto;
    padding: 0;
    border-radius: 16px;
    opacity: 1;
    scale: 1;
    transition: opacity 160ms ease-out, scale 160ms ease-out,
                overlay 160ms allow-discrete, display 160ms allow-discrete;

    @starting-style {
      &[open] {
        opacity: 0;
        scale: 0.96;
      }
    }

    &:not([open]) {
      opacity: 0;
      scale: 0.96;
    }

    &::backdrop {
      background: light-dark(rgb(0 0 0 / 0.4), rgb(91 112 131 / 0.4));
      backdrop-filter: blur(2px);
      transition: opacity 160ms ease-out, overlay 160ms allow-discrete, display 160ms allow-discrete;
    }

    @starting-style {
      &[open]::backdrop {
        opacity: 0;
      }
    }
  }

  form {
    display: grid;
    grid-template-rows: auto 1fr auto auto;
    max-block-size: inherit;
  }

  header {
    padding: 20px 24px 8px;

    h2 {
      margin: 0;
      font-size: 20px;
      font-weight: 800;
      line-height: 24px;
    }
    p {
      margin: 4px 0 0;
      color: var(--quiet);
      font-size: 15px;
      line-height: 20px;
      text-wrap: pretty;
    }
  }

  ol {
    display: grid;
    gap: 12px;
    margin: 0;
    padding: 12px 24px;
    list-style: none;
    overflow-y: auto;
    overscroll-behavior: contain;
    scrollbar-gutter: stable;
  }

  li {
    display: grid;
    gap: 8px;
    padding: 12px;
    border: 1px solid var(--line);
    border-radius: 12px;

    &:has(:focus-visible) {
      border-color: var(--accent);
    }
  }

  .row {
    display: flex;
    gap: 4px;
    align-items: center;
  }

  input, textarea {
    box-sizing: border-box;
    inline-size: 100%;
    padding: 8px 12px;
    border: 1px solid var(--line);
    border-radius: 8px;
    background: var(--paper);
    color: inherit;
    font: inherit;
    font-size: 15px;
    line-height: 20px;
    outline: none;

    &::placeholder {
      color: var(--quiet);
    }
    &:focus {
      border-color: var(--accent);
      box-shadow: 0 0 0 1px var(--accent);
    }
  }

  input {
    flex: 1;
    font-weight: 700;
  }

  textarea {
    field-sizing: content;
    min-block-size: 3lh;
    max-block-size: 12lh;
    resize: vertical;
  }

  button {
    font: inherit;
    cursor: pointer;
  }

  button.icon {
    flex: none;
    display: grid;
    place-items: center;
    inline-size: 34px;
    block-size: 34px;
    padding: 0;
    border: none;
    border-radius: 50%;
    background: none;
    color: var(--quiet);
    font-size: 16px;

    &:hover:not(:disabled) {
      background: var(--hover);
      color: var(--ink);
    }
    &.danger:hover {
      color: var(--x-fg-destructive);
      background: var(--x-bg-destructive);
    }
    &:disabled {
      opacity: 0.35;
      cursor: default;
    }
  }

  button.add {
    justify-self: start;
    margin: 0 24px 4px;
    padding: 8px 12px;
    border: none;
    border-radius: 9999px;
    background: none;
    color: var(--accent);
    font-weight: 700;

    &:hover {
      background: color-mix(in oklab, var(--accent) 10%, transparent);
    }
  }

  footer {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    align-items: center;
    padding: 16px 24px 20px;
    border-block-start: 1px solid var(--line);

    .grow {
      flex: 1;
    }
    button {
      min-block-size: 36px;
      padding: 0 16px;
      border-radius: 9999px;
      font-size: 15px;
      font-weight: 700;
    }
    .secondary {
      border: 1px solid var(--line);
      background: none;
      color: var(--ink);

      &:hover {
        background: var(--hover);
      }
    }
    .primary {
      border: none;
      background: var(--ink);
      color: var(--paper);

      &:hover {
        background: var(--x-btn-primary-hover);
      }
    }
  }
}
")

;; Entry points

(defn el [id] (js/document.getElementById id))

(defn take-over! [e]
  (.preventDefault e)
  (.stopImmediatePropagation e))

(defn showing? [id selector]
  (boolean (some-> (el id) (.matches selector))))

(defn on-grok-button
  "Takes a click, Enter, or Space on a post's Grok button from X, when the post is found. X's own keydown handler opens Grok without a click."
  [dispatch e]
  (when-let [post (some-> (grok-button (.-target e)) post-from-button)]
    (take-over! e)
    (dispatch [[:menu/ax.toggle post]])))

(defn on-keydown
  "Escape closes the menu or the dialog. X cancels Escape for its own shortcuts, so the browser doesn't."
  [dispatch e]
  (case (.-key e)
    "Escape" (cond
               (showing? menu-id ":popover-open") (do (take-over! e)
                                                       (dispatch [[:menu/ax.dismiss true]]))
               (showing? dialog-id "[open]") (do (take-over! e)
                                                  (dispatch [[:config/ax.cancel]])))
    ("Enter" " ") (on-grok-button dispatch e)
    nil))

(defn on-pointerdown
  "Closes the menu when a pointer goes down outside it. Grok buttons are left to the click."
  [dispatch e]
  (let [target (.-target e)]
    (when (and (showing? menu-id ":popover-open")
               (not (.contains (el menu-id) target))
               (not (grok-button target)))
      (dispatch [[:menu/ax.dismiss false]]))))

(defn listeners
  "The window listeners, dispatching to `dispatch`."
  [dispatch]
  [["click" (partial on-grok-button dispatch)]
   ["keydown" (partial on-keydown dispatch)]
   ["pointerdown" (partial on-pointerdown dispatch)]])

;; Effects

(defn focus-menu-item!
  "Focuses the first, last, next, or previous item in the menu. The prompt input is the first."
  [id target]
  (let [items (vec (.querySelectorAll (el id) "textarea, [role=menuitem]"))
        n (count items)
        i (.indexOf items js/document.activeElement)]
    (when (pos? n)
      (.focus (items (case target
                       :first 0
                       :last (dec n)
                       :next (mod (inc i) n)
                       :prev (mod (dec i) n)))))))

(defn render! [root-id state]
  (r/render (el root-id) (view state)))

(defn append-element!
  "Appends a new `tag` element with `id` to `parent`, and returns it."
  [parent tag id]
  (let [element (js/document.createElement tag)]
    (set! (.-id element) id)
    (.append parent element)
    element))

(defn listen! [window-listeners]
  (set! (.-pezXGrokPresetsListeners js/window) window-listeners)
  (doseq [[event-type f] window-listeners]
    (.addEventListener js/window event-type f #js {:capture true})))

(defn unlisten! []
  (doseq [[event-type f] (.-pezXGrokPresetsListeners js/window)]
    (.removeEventListener js/window event-type f #js {:capture true})))

(defn mount!
  "Puts the Grok menu on the page and takes X's Grok buttons. Replicant and the listeners dispatch to `dispatch`, and state changes render."
  [dispatch root-id style-id]
  (set! (.-textContent (append-element! js/document.head "style" style-id)) css)
  (append-element! js/document.body "div" root-id)
  (r/set-dispatch! (fn [replicant-data actions] (dispatch actions replicant-data)))
  (listen! (listeners dispatch))
  (add-watch !state ::render (fn [_ _ old new]
                               (when (not= old new)
                                 (render! root-id new)))))

(defn unmount!
  "Gives X its Grok buttons back and removes the Grok menu from the page."
  [root-id style-id]
  (unlisten!)
  (some-> (el root-id) .remove)
  (some-> (el style-id) .remove)
  (remove-watch !state ::render))

(defn show-menu!
  "Shows the menu at `source`, then pins its top edge where it opened, relative to `source`, so a growing prompt pushes the menu down also when it opened above."
  [id source]
  (let [menu (el id)]
    (.removeAttribute menu "style")
    (.showPopover menu #js {:source source})
    (let [anchor (.getBoundingClientRect source)
          top (.-offsetTop menu)]
      (set! (.. menu -style -cssText)
            (str "position-anchor: auto; position-area: none; position-try-fallbacks: none; margin: 0;"
                 " top: calc(anchor(top) + " (- top (.-top anchor)) "px);"
                 " left: calc(anchor(left) + " (- (.-offsetLeft menu) (.-left anchor)) "px);"
                 " max-block-size: " (- js/innerHeight top 16) "px;")))))

(defn hide-menu! [id]
  (let [menu (el id)]
    (when (.matches menu ":popover-open")
      (.hidePopover menu))))

(defn load-stored
  "Returns a promise of the stored value for each storage key in `storage-keys`, under the same key."
  [storage-keys]
  (-> (js/Promise.all (into-array (map storage/get (vals storage-keys))))
      (.then #(zipmap (keys storage-keys) %))))

(defn perform-effect! [dispatch [effect & [arg :as args]]]
  (case effect
    :script/fx.mount (apply mount! dispatch args)
    :script/fx.unmount (apply unmount! args)
    :script/fx.render (apply render! args)
    :storage/fx.load (load-stored arg)
    :storage/fx.save (apply storage/set! args)
    :grok/fx.open (let [[component request] args]
                    (.call (.-_openGrok component) component (clj->js request)))
    :menu/fx.show (apply show-menu! args)
    :menu/fx.hide (hide-menu! arg)
    :menu/fx.focus (apply focus-menu-item! args)
    :dialog/fx.show-modal (.showModal (el arg))
    :dialog/fx.close (.close (el arg))
    :dom/fx.focus (some-> arg .focus)
    :dom/fx.select (doto (el arg) .focus .select)
    :dom/fx.clear-style (.removeAttribute (el arg) "style")
    :dom/fx.prevent-default (.preventDefault arg)
    (js/console.warn "x-grok-presets: unhandled effect" (pr-str effect))))

;; Dispatch

(defn await-fx? [fx]
  (= :uf/await (first fx)))

(defn replace-prev-result [form prev-result]
  (walk/postwalk #(if (= :uf/prev-result %) prev-result %) form))

(defn prepared-fx
  "Returns the effect without its `:uf/await` marker, and with `prev-result` in place of `:uf/prev-result`."
  [raw-fx prev-result]
  (replace-prev-result (cond-> raw-fx (await-fx? raw-fx) (-> rest vec))
                       prev-result))

(defn perform-fx!
  "Performs the effect. Returns its result when it is awaited, otherwise `prev-result`."
  [dispatch raw-fx prev-result]
  (let [result (perform-effect! dispatch (prepared-fx raw-fx prev-result))]
    (if (await-fx? raw-fx) result prev-result)))

(defn ^:async execute-effects!
  "Runs the effects in order. The ones marked `:uf/await` are awaited, and their result is `:uf/prev-result` for the rest."
  [dispatch fxs]
  (loop [[raw-fx & remaining] fxs
         prev-result nil]
    (if raw-fx
      (recur remaining (cond-> (perform-fx! dispatch raw-fx prev-result)
                         (await-fx? raw-fx) await))
      prev-result)))

(defn dispatch!
  ([actions] (dispatch! actions nil))
  ([actions replicant-data]
   (let [uf-data {:uf/uuid (str (random-uuid))
                  :uf/replicant-data replicant-data}
         {:uf/keys [db fxs dxs]} (handle-actions @!state uf-data actions)]
     (reset! !state db)
     (if (seq fxs)
       (-> (execute-effects! dispatch! fxs)
           (.then (fn [prev-result]
                    (when (seq dxs)
                      (dispatch! (replace-prev-result dxs prev-result))))))
       (when (seq dxs)
         (dispatch! dxs))))))

;; Shell

(dispatch! [[:script/ax.install]])

(comment
  (def sample-preset {:preset/id "summarize"
                      :preset/name "Summarize"
                      :preset/text "Summarize this post and its thread."})
  (handle-action {:grok/presets [sample-preset]} {} [:config/ax.open])
  (handle-action {:grok/draft [sample-preset]} {:uf/uuid "new"} [:config/ax.add])
  (handle-action {:grok/draft [{:preset/name "" :preset/text " Explain like I'm five, and keep it short please "}
                               {:preset/name "Empty" :preset/text "  "}]}
                 {}
                 [:config/ax.save])
  (grok-request {:post/url "https://x.com/pappapez/status/1" :post/id "1"} sample-preset)
  (dispatch! [[:config/ax.open]])

  ;; Install these presets, replacing the saved ones
  (dispatch! [[:db/ax.assoc :grok/draft
               [{:preset/id "summarize"
                 :preset/name "Summarize with context"
                 :preset/text
                 "I want to know what this post is about, and I lack the context, so please start with establishing that. Then a summary of the thread, with the context as backdrop. No judging or fact checking, please. Keep it reasonably brief without resorting to short-codes. Plain English."}
                {:preset/id "swedish"
                 :preset/name "What's the joke?"
                 :preset/text
                 "Explain the context behind this and summarize the post and its thread in a way that I can figure out what the joke is. Keep it reasonably brief without resorting to short-codes. Plain English."}
                {:preset/id "sources"
                 :preset/name "Find sources"
                 :preset/text
                 "Find the primary sources for what this post says or shows. List them with links."}
                {:preset/id "fact-check"
                 :preset/name "Fact-check the claims"
                 :preset/text
                 "Fact-check the claims in this post. For each claim, say whether it holds up, and cite your sources. Keep it reasonably brief without resorting to short-codes. Plain English."}
                {:preset/id "counter"
                 :preset/name "Provide counterarguments"
                 :preset/text
                 "Give the strongest counterarguments to this post, fairly and with sources. Keep it reasonably brief without resorting to short-codes. Plain English."}]]
              [:config/ax.save]])

  (storage/remove! presets-key)
  (storage/remove! prompt-key)
  (dispatch! [[:script/ax.uninstall]])
  (dispatch! [[:script/ax.install]])
  :rcf)
