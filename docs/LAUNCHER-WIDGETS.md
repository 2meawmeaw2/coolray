# Launcher card row — what a widget needs to appear, fit and look native

Workstream W2 of [PLAN.md](PLAN.md). Companion to [STOCK-UX.md](STOCK-UX.md) §2.1.
Read off the car and out of the launcher APK (`com.flyme.auto.launcher`
1.0.20250226G(72), `/system/priv-app/GeelyAutoLauncher`) on 2026-09-25.

**Evidence tags:** **[measured]** = seen on the car (dumpsys, logcat, screenshot
pixels, content query). **[code]** = read from `dexdump -d` of the launcher (method
name + dex code offset, e.g. `@2348d4`). **[res]** = read from `aapt dump` of an APK.
**[AOSP]** = standard Android 9 framework behaviour, not re-read from this device.
**[inferred]** = reasoning, not yet exercised. Nothing was installed or tapped.

Class prefix `c.f.a.l.m.aicy` = `com.flyme.auto.launcher.main.aicy`.

---

## 0. Priority answers (asked before the whitelist overlay goes on the car)

### 0.1 A provider with no `minWidth`/`minHeight` (dumpsys `min=(0x0)`) — accepted, 1×1 spans, drawn at full card size

`TirePressureWidget` and `AtmosphereLightWidget` declare no `minWidth`, `minHeight`
or `resizeMode` [res: `xml/tire_pressure_widget`, `xml/atmosphere_light_widget` in
Settings]. Path through the launcher with 0 sizes:

| Step | Code | Result with 0×0 |
|---|---|---|
| Listed? | `WidgetViewModel.loadAllWidget @234c9c` | Only two tests: `widgetCategory & 1` (home screen — both have `widgetCategory=1`) and whitelist `contains(provider.flattenToString())`. **No size test anywhere** |
| Converted | `AicyWidgetProviderInfo.fromProviderInfo @23122c` | Parcel copy, `type = 1` (AppWidget), then `initSpans` |
| Spans | `AicyWidgetProviderInfo.initSpans @2313a4` | `spanX = max(1, ceil((minWidth + padL + padR) / 200f))`. The divisor is the cell size (200 × 100 px, constants), never the widget size, so **no divide-by-zero**. With padding 12+12 / 4+20 (§4) → spanX 1, spanY 1, minSpanX 1, minSpanY 1. Even with zero padding the `max(1, …)` floors at 1 |
| `getMinSpans @231074` | returns (-1,-1) when `resizeMode = 0` | **Not called** by any aicy code (its only caller is Launcher3's own `LauncherAppWidgetProviderInfo` path) |
| Options bundle | `getDefaultOptionsForWidget @2310e8` | appWidgetMin/MaxWidth 176, Min/MaxHeight 76 (dp). Positive, harmless, and wrong for every widget anyway (§4) |
| Drawn size | `BoundWidgetAdapter.createItemView @231d5c` | Host view gets `LayoutParams(getWidth(), getHeight())` = **432 × 144 px for every widget**, spans ignored |
| Edit-panel tile | `AllWidgetAdapter$ItemViewHolder.bind @2315f8` | `loadPreviewImage` → Settings ships `ic_tire_pressure_card`, **432×144**, day + `night-mdpi` [res] |

**Verdict [code]:** a 0×0 provider is accepted, laid out and rendered exactly like the
stock cards. Settings' tyre-pressure widget was plainly built for this row (preview
at the row's exact size, both themes). What its live content looks like on this petrol
car is unverified — owner test T3.

### 0.2 A bound widget whose component leaves the whitelist — dropped, and its DB row deleted

At every load of the card row [code]:

1. `WidgetViewModel.<init> @23458c` → `initWidgetWhiteList @2348d4` reads
   `array/all_aicy_widget_whitelist` → `loadAllWidget` builds `mAllWidgets` =
   whitelist ∩ installed home-screen providers.
2. `loadBoundWidget(false) @234df0` (the `preload_aicy_widget1` pref is already
   `true` on this car [measured]) queries `aicy_widget_default` ordered by position.
3. `WidgetViewModel$1.onQueryComplete @233be8` → `filterValidCustomBoundWidgets
   @234860` / lambda `@234b08`: a row is kept **only if
   `mAllWidgets.containsKey(component)`**. Kept rows are renumbered 0,1,2…; the rest
   go to an "invalid" list.
4. Invalid list → `deleteBoundWidgetFromDB(List) @234818` → batch
   `DELETE … WHERE component = ?` on `aicy_widget_default`. **The row is gone for
   good.** Renumbered survivors are written back (`updateBoundWidgetsFromDB`).
5. If nothing survives, `notifyBoundWidgetsChanged @2350a0` logs "bound widget list
   is empty, restore default settings" and `resetCustomBoundWidgets @2351c8` reloads
   `default_aicy_widget`. Cannot happen here: the stock cards stay whitelisted.
6. Host side: the bound-list observer (`AicyWidgetFragment` lambda$15 `@22fcf4`)
   deletes every host-2048 appWidgetId whose provider is no longer bound, and
   `onCreate @23020c` calls `deleteHost()` anyway. Nothing is left orphaned.

No crash in this path (it tests `containsKey` before use). Same outcome when Drive
Assist is **uninstalled** with the overlay still on:
`updateInstalledAppWidgetsForPackage @235414` drops its entries and reloads.

**When it happens:** only when a new `WidgetViewModel` is built — launcher process
start, or activity relaunch (`onDestroyView @230394` clears the ViewModelStore, so a
relaunch always builds a fresh one). Removing an overlay makes Android 9 relaunch the
target's activities [AOSP, inferred], so the card should vanish right away; if that
relaunch doesn't happen, it vanishes at the next launcher start instead.

**Rollback consequence:** clean, but lossy. Re-installing the overlay lists the
widgets again, but the driver must re-add the cards; placement is not remembered.

**Known edge [code, low risk, stock behaviour]:** `addCustomBoundWidget`,
`removeCustomBoundWidget` and `resortCustomBoundWidgets` call
`mAllWidgets.get(c).type` without a null check. If a whitelisted package is
uninstalled *while the edit panel is open*, the ~0.5 s before the async reload
could NPE the launcher. Not triggered by removing the overlay.

### 0.3 French and Arabic (RTL)

| Item | Finding |
|---|---|
| Launcher | `android:supportsRtl="true"` [res, manifest] |
| Row container | `DragListView` extends horizontal `LinearLayout` inside `SpringHorizontalScrollView` (`HorizontalScrollView`) [code]. A horizontal LinearLayout mirrors in RTL, so the **card order should mirror** (first card on the right) [AOSP, inferred] |
| Row padding | `paddingLeft/Right` = 56/30 px, absolute, **not mirrored** [res `fragment_aicywidget`] |
| Drag / reorder | `DragListView` computes translations from indices; no `isLayoutRtl`/`getLayoutDirection` call anywhere in it [code]. Drag animations may run the wrong way in Arabic [inferred] — owner test T9 |
| Delete badge | `BadgeContainer` reads `getLayoutDirection()` [code] — badge corner mirrors |
| Scroll start | Fragment calls `horizontalScrollContainer.scrollTo(0,0)` after load [code]. With > 4 cards in RTL this may open on the *end* of the row [inferred] |
| Host view | `AppWidgetHostView` inherits the launcher's layout direction [AOSP] |
| Widget views | RemoteViews inflate in a context of the **widget's** package. On Android 9 `View.isRtlCompatibilityMode()` checks *that app's* `supportsRtl`: without `android:supportsRtl="true"` in Drive Assist's manifest, the card stays LTR under Arabic [AOSP] |
| Stock cards | Flyme Link uses `layout_marginLeft/Right` [res] — the stock cards themselves won't fully mirror. Not ours to fix |

What a widget layout must do: `supportsRtl="true"`; only `*Start/*End` attributes
(`paddingStart`, `layout_marginStart`, `layout_alignParentStart`, `gravity="start"`,
`textAlignment="viewStart"`); `android:autoMirrored="true"` only on directional
vector icons (arrows, chevrons), never on climate +/- or numerals; ship
`values-fr/` and `values-ar/` strings. French runs ~20–30 % longer than English
in a fixed 432 px card: every TextView `singleLine` + `ellipsize="end"`. Arabic
digits: Android 9 formats numbers with Arabic-Indic digits (٢٣) under `ar`
[AOSP]. Choose deliberately — to match the stock UI, look at what the Flyme clock
shows in Arabic (T9).

---

## 1. What puts a provider in the edit panel's "all widgets" list

| Condition | Evidence |
|---|---|
| Must be a normal AppWidget returned by `AppWidgetManager.getInstalledProviders()` (calling user; the launcher and every widget on this car are user 0) | `loadAllWidget @234c9c` [code]; `dumpsys appwidget` user:0 [measured] |
| `widgetCategory & 1` (home_screen). Omitting the attribute defaults to home_screen | `@234c9c` +0x1e [code]; default [AOSP] |
| **Exact string** `ComponentName.flattenToString()` = long form `pkg/fully.qualified.Class`, compared with `List.contains` (no trimming, no short `.Class` form) | `@234c9c` +0x63 [code]; stock array is long form [res] |
| No size, span, permission or signature test | whole method [code] |
| Plugin widgets (`PluginWidgetProviderInfo`, type 2, `AicyPluginManager`) are **not** fed by the whitelist; only AppWidgets are | `loadAllWidget` enumerates AppWidgetManager only [code] |
| `isCustomWidget()` = false for AppWidgets, true only for plugins (they get an `AicyAppWidgetHostView` without binding) | `@231218`, `AicyAppWidgetHost.createView @22d608` [code] |
| Binding: `AppWidgetManager.bindAppWidgetIdIfAllowed` with no user prompt; the launcher holds `BIND_APPWIDGET` | `AicyWidgetFragment.bindWidgetIfAllowed @22f170` [code]; manifest [res] |
| Panel order: unbound first, then bound; each group in **whitelist order** | comparator `@234470` [code] |
| `recommend_aicy_widget` (empty on this car) would create undeletable "recommended" cards | `initWidgetWhiteList`, `isBoundWidgetEnableEdit` [code, res] |

Overlay note for WL: an overlay replaces the whole `string-array`. The WL overlay repeats
all 9 stock entries first, in long form — correct.

**When the list is rebuilt** [code]:

| Trigger | What reloads |
|---|---|
| New `WidgetViewModel` (launcher start, activity relaunch, `onDestroyView` clears the store) | whitelist + all + bound |
| `Settings.Global auto_show_mode` changes (demo mode; currently unset [measured]) | whitelist + all + bound (`WidgetViewModel$2.onChange @233d70`) |
| `PACKAGE_ADDED/CHANGED/REPLACED/REMOVED/FULLY_REMOVED` for a package that has a whitelist entry starting with `pkg/` | that package's providers, 500 ms later (`registerReceiver @235150`, `updateInstalledAppWidgetsForPackage @235414`). Uses the **in-memory** whitelist |
| Overlay enabled/removed | not listened for. Relies on the relaunch Android 9 does for the target app [AOSP, inferred] |
| `AppWidgetHost.onProvidersChanged` | ignored (`notifyWidgetProvidersChanged` is empty) |

So both install orders work: overlay first, then a Drive Assist build with widgets
(PACKAGE_REPLACED matches `com.geely.drivemem/`), or Drive Assist first, then overlay.

## 2. Load-time filtering and rollback

Answered in §0.2. `resetCustomBoundWidgets` ("Reset" button in edit mode) rebuilds the
row from `default_aicy_widget`, which holds none of our widgets.

## 3. How many cards

`MAX_CUSTOM_WIDGET_NUM` = `integer/max_custom_widget_num` (0x7f0a0046) = **100**,
default config only [res; read in `WidgetViewModel.<clinit> @234558`]. Past it:
toast `aicy_widget_size_limit`. The row is a horizontal scroll view: 4 cards fill
the 1920 px screen, a 5th scrolls. The exposure-tracking code counts cards from
index 4 onward as they scroll in (lambda$13 `@22faa0`) [code]. The last card cannot
be removed (`removeCustomBoundWidget @234278`; the toast text is hard-coded Chinese).

## 4. Size and span arithmetic

| Constant | Resource | Value on this screen (sw1080dp) |
|---|---|---|
| `MAX_WIDGET_WIDTH` × `HEIGHT` | `dimen/aicy_max_widget_width/height` | **432 × 144 px** [res] = measured card 56–488 × 792–936 [measured] |
| `WIDGET_CELL_SIZE` | `dimen/aicy_widget_cell_width/height` | 200 × 100 px [res] |
| Framework widget padding (`getDefaultPaddingForWidget`, launcher's resources) | `android:dimen/default_app_widget_padding_*` sw720dp | L 12, T 4, R 12, B 20 dp [res, framework-res from the car] |
| Host view padding | `AicyAppWidgetHostView.setPadding @237424` forces 0,0,0,0 | **0** [code] |

`initSpans`: `spanX = max(1, ceil((minWidth+24)/200))`, `spanY = max(1,
ceil((minHeight+24)/100))`, `minSpanX/Y` the same from `minResizeWidth/Height`
(which default to minWidth/Height). `getDefaultOptionsForWidget` then reports
`min/maxWidth = min(432, span·200) − 24`, `min/maxHeight = min(144, span·100) − 24`,
and uses the **X span for the height too** (bug) [code]. These options never match the
real view: the host view is always **432 × 144 px, padding 0**. W3 must lay out for
that fixed size and ignore `getAppWidgetOptions`.

| Declared | spans | options (dp) | drawn |
|---|---|---|---|
| 432 × 144 dp (Flyme Link's own values) | 3 × 2 | 408 × 120 | 432 × 144 |
| 40 × 40 dp (Recent apps) | 1 × 1 | 176 × 76 | 432 × 144 |
| none (Tyre pressure) | 1 × 1 | 176 × 76 | 432 × 144 |

**There is no 2-wide card.** `AicyWidgetProviderInfo.getWidth/getHeight @2312b0/@231298`
return the constants whatever the spans are [code].

## 5. Entering edit mode

| Action | Evidence |
|---|---|
| **Long-press a card, ~0.5 s**, gear in **P** | `DragListView$InnerListenerImpl.onLongClick @238dac` → `BoundWidgetAdapter.onItemLongClick` → fragment lambda$12 `@22fa60` → `enableEditModeInternal(true,…) @22f720` [code]. Logcat 11:38:15.599 finger down on a card → 11:38:16.113 `go to state AICY_STATE_EDIT` [measured] |
| Not in P → no edit mode; toast "It can only be edited under park gear" (`string/aicy_widget_can_not_edit`) | `onLongClick` +0x11 `RestrictionManagerUtil.isGearPark()` [code] |
| Leaving P while editing → edit mode is closed | lambda$new$0 `@230030` (restriction listener, `isGearPark(gear)`) [code] |
| Add a card: tap a tile in the panel (appended at the end) or drag it into the row. Panel hint: `add_widget_note` | `lambda$initAllWidgetList$17`, `AllWidgetListDragListener` [code] |
| Remove: delete badge at the card's top corner. Logcat 11:38:17–19: three taps at y≈794, "remove widget … from position N" + `deleteAppWidgetId` [measured] | lambda$11, `removeCustomBoundWidget` [code] |
| Exit: "Submit", tap outside (scrim), Back. Logcat 11:38:28 tap at (161,274) → `AICY_STATE_NOMAL` [measured] | lambda$8/$6, `onBackPressed` [code] |
| Also: "Reset" (defaults), "Setting" (dialog, content unread), a vertical drag on the panel (`ScrollEditPanel`, `AicyWidgetFragment$6.onFinish`). Whether the drag also opens the panel from normal mode, and whether it skips the P check, is unverified | [code] |

Heads-up **[measured]**: the logcat above is a real edit session on the head unit at
11:38 on 2026-09-25 (finger touches, not adb). It removed the Flyme Link, Music and
Cloud cards. The row now holds only "Application Suggestion" (`content query` of
`aicy_widget_default` returns 1 row). "Reset" in edit mode restores the stock set.

## 6. Rendering in the row

| Property | Value | Evidence |
|---|---|---|
| Host view | exactly 432 × 144 px, gravity CENTER, inside `widget_container` (LinearLayout 432 × 144) | `createItemView @231d5c`, layout `item_aicy_bound_widget` [code, res] |
| Card background (normal) | `drawable/bg_blur_app_widget`: `color/aicy_widget_background` **#F2FFFFFF day / #FA15191F night**, corners 4 dp | `BoundWidgetAdapter.updateView @232888`, `$1 @231cb4` [code, res]. Screenshot: day card (243,244,244), night (21,26,31) = #15191F, uniform over a varying wallpaper [measured] |
| Card background (edit mode) | `bg_deferred_aicy_widget`: #FFFFFFFF / #8C000000, radius 4 px, drawable alpha 140 (highlight 204) | `WidgetConstants$AnimParams` [code, res] |
| Clip | `clipToOutline`, rounded rect, `dimen/aicy_widget_item_radius` = **4 px** (a 24 px value sits in a `v999` config, which never matches) | `WidgetConstants$1.getOutline @2330ac` [code]; corner anti-aliased over ~4 px [measured] |
| Padding added by host | none (forced 0) | `@237424` [code] |
| Scaling | none in the row. On press the whole card shrinks (`PressShrinkState`); on long-press it grows | `BoundWidgetAdapter` lambda$8, `WidgetPressStateAnimController` [code] |
| Stock widgets' own root background | **none** (Recent apps, Music, Flyme Link, Cloud) — they show the launcher's card | layouts [res] |
| Day/night | launcher follows the system uiMode (`configChanges` has uiMode; `onConfigurationChanged @230194`). Logcat 11:45:16 `uiMode=19 → 35` (day → night) [measured] | |
| Night switch side effect | **all bound widgets are deleted and re-bound with new appWidgetIds** (`updateUIMode @230ef0`). Logcat: `deleteAppWidgetId 628` → `createView appWidgetId=630` [measured] | |
| Inflation context | `LauncherApplication` context (`createItemView`), so the widget's `-night` resources follow the system night mode [code, AOSP] | |
| Inflation failure | error view `layout/appwidget_not_ready` = an empty View [res] | |

### Stock look, resolved (sw1080dp; all px = dp here)

| Token | Day | Night | Used by |
|---|---|---|---|
| Title text | #E6000000 (black 90 %) | #E6FFFFFF | Music `app_widget_title_text_color`, Cloud #E5 |
| Secondary text | #66000000 (40 %) | #66FFFFFF | Flyme Link `white_40`, Cloud, Recent-apps title |
| Accent / action text | #FF0088FF | #FF0088FF | Music subtitle, Flyme Link "connect" |
| Divider | #1A000000, 1 × 48 px | #1AFFFFFF | Music |
| Icon stroke | #1A000000, 1 px | #26FFFFFF | Recent apps |

| Flyme type style | Size / line height | Font | Stock use |
|---|---|---|---|
| H1 / H2 / H3 | 36/50, 28/40, 30/45 | — | — |
| B1.Medium | **26 / 36** | sans-serif-medium | card titles (Music, Flyme Link, Cloud) |
| B2 | 24 / 34 | | |
| C1.Medium | **22 / 30** | sans-serif-medium | subtitles |
| C2.Regular | **20 / 28** | weight 400 | Recent-apps heading "Application Suggestion" |
| L2 / L3 (large numerals) | 44/62, 40/56 | medium | — |
| N1 | 56 / 80 | | — |

Sizes are `px` resources in the stock apps (no font scaling).

| Layout metric | Value | Source |
|---|---|---|
| Side margins | 40 px start and end | Flyme Link, Recent apps |
| Top/bottom margin | 32 px (Flyme Link text), 16/8 px (Recent heading) | |
| Icon | 64 px (Recent apps), 80 px (Cloud), 106 px cover (Music) | |
| Icon gap | 32 px (Recent apps), 20 px icon→text (Cloud) | |
| Icon corner | 4 px | `widget_recent_application_app_icon_radius` |

## 7. Clicks

`AicyWidgetClickHandler.onClickHandler @22e290` logs an analytics event
`la_CardClick_ev` with `card_name` = the provider's label, then calls the standard
`RemoteViews.OnClickHandler` [code]. Normal `setOnClickPendingIntent` works. **No gear or
driving check** in the launcher. In edit mode the host view is disabled
(`updateView` sets it `!editMode`), so taps do nothing. Driving restrictions are
the widget's job: the stock Recent-apps card enforces "launch in parking gear only"
itself [code, strings]. Keyboard/knob "direct click" is off
(`shouldAllowDirectClick` = false).

## 8. Preview and label in the edit panel

Tile = `ImageView` **432 × 144 px, `scaleType=fitXY`**, over `bg_deferred_aicy_widget`
(alpha 140), clipped to 4 px corners; 3 columns (`ALL_WIDGET_LIST_SPAN_COUNT`) [res
`item_aicy_all_widget`, code]. Image = `AppWidgetProviderInfo.loadPreviewImage(ctx, 160)`
(`getPreviewDrawable @2310b8`). With no `previewImage` the tile is **empty**: no icon
fallback [AOSP]. The label row exists but is `visibility=gone`, so the label is never
shown, only sent to analytics. Label = receiver `android:label` (else app label).
Every stock preview is **432 × 144** with a `-night` twin [res: Recent, Music, Flyme
Link, Tyre pressure, Atmosphere].

## 9. Everything else a third-party widget must respect

| Rule | Why |
|---|---|
| Never key state on appWidgetId; on every `onUpdate` push the current views to **all** ids (`updateAppWidget(ComponentName, views)`) quickly | ids change at every launcher start (`deleteHost()` in `onCreate`) and every day/night switch [code, measured] |
| `initialLayout` must look finished ("--" placeholders), both themes | shown until the first update after each re-bind |
| Colours in `values/` + `values-night/`, never computed from `Configuration` in the app | inflation uses the launcher's config [code, AOSP] |
| Root view: **no background** | the launcher already paints the card (#F2FFFFFF / #FA15191F) [code] |
| RemoteViews classes on Android 9: `FrameLayout`, `LinearLayout`, `RelativeLayout`, `GridLayout`, `TextView`, `Button`, `ImageView`, `ImageButton`, `ProgressBar`, `Chronometer`, `TextClock`, `AnalogClock`, `ViewFlipper`, `AdapterViewFlipper`, `ListView`, `GridView`, `StackView`, `ViewStub`. **Not** plain `View`, no subclasses (AppCompat…), no `CheckBox`/`Switch`/`RadioButton` (API 31+). Use a `TextView` with a background for dividers, as Music does | [AOSP 9] |
| No slider / seek bar; `setColorStateList` etc. are API 31+ | [AOSP 9] |
| Updates: no framework throttle; the host stops listening while the launcher is paused and AppWidgetService keeps only the latest views [AOSP]. Push on data change, ≤ 1 Hz; prefer `partiallyUpdateAppWidget`; avoid bitmaps (IPC size) | |
| `updatePeriodMillis="0"`; data pushes come from Drive Assist's own service | |
| `autoAdvanceViewId` works (`AicyAppWidgetHostView.checkIfAutoAdvance`) if a flipper is ever wanted | [code] |
| `android:exported="false"` on the receiver is fine — the launcher's own `RecentApplicationWidget` is non-exported and bound [res, measured] | |
| Launch Drive Assist once after install before adding a card (stopped-state apps may miss APPWIDGET_UPDATE) | [inferred] |

---

## Spec for W3

Components (contract with WL): `com.geely.drivemem/com.geely.drivemem.widget.FuelWidget`,
`…ClimateWidget`, `…TripWidget`. They must be `AppWidgetProvider` receivers at exactly
these class names.

### Manifest

```xml
<application android:supportsRtl="true" …>
  <receiver android:name=".widget.FuelWidget"
            android:label="@string/card_fuel_label"
            android:exported="false">
    <intent-filter>
      <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
    </intent-filter>
    <meta-data android:name="android.appwidget.provider"
               android:resource="@xml/card_fuel_info" />
  </receiver>
  <!-- ClimateWidget, TripWidget: same shape -->
</application>
```

### `res/xml/card_fuel_info.xml`

```xml
<appwidget-provider xmlns:android="http://schemas.android.com/apk/res/android"
    android:minWidth="432dp"
    android:minHeight="144dp"
    android:resizeMode="none"
    android:updatePeriodMillis="0"
    android:widgetCategory="home_screen"
    android:initialLayout="@layout/card_fuel"
    android:previewImage="@drawable/card_fuel_preview" />
<!-- previewImage: drawable-mdpi/…_preview.png AND drawable-night-mdpi/…_preview.png
     (the stock layout), both exactly 432 x 144 px, drawn on the
     card colour (#F2FFFFFF / #FA15191F) so the tile matches the stock tiles. -->
```

432 × 144 dp gives spans 3 × 2 and bogus options; the launcher ignores them (§4).
A launcher other than Flyme sizes it like the Flyme Link card.

### Colours — `values/colors.xml` / `values-night/colors.xml`

```xml
<!-- values/ -->                                  <!-- values-night/ -->
<color name="card_text_primary">#E6000000</color>   <color name="card_text_primary">#E6FFFFFF</color>
<color name="card_text_secondary">#66000000</color> <color name="card_text_secondary">#66FFFFFF</color>
<color name="card_accent">#FF0088FF</color>         <color name="card_accent">#FF0088FF</color>
<color name="card_divider">#1A000000</color>        <color name="card_divider">#1AFFFFFF</color>
<!-- only for previews / non-Flyme hosts, never as the widget root background: -->
<color name="card_bg">#F2FFFFFF</color>             <color name="card_bg">#FA15191F</color>
```

### Layout skeleton `res/layout/card_fuel.xml` (RemoteViews-safe, 432 × 144, RTL-ready)

```xml
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/card_root"
    android:layout_width="match_parent" android:layout_height="match_parent"
    android:orientation="horizontal" android:gravity="center_vertical"
    android:paddingStart="40dp" android:paddingEnd="40dp">   <!-- no background -->

  <ImageView android:id="@+id/card_icon"
      android:layout_width="64dp" android:layout_height="64dp"
      android:src="@drawable/ic_card_fuel" />

  <LinearLayout android:layout_width="0dp" android:layout_height="wrap_content"
      android:layout_weight="1" android:layout_marginStart="20dp"
      android:orientation="vertical">
    <!-- B1.Medium -->
    <TextView android:id="@+id/card_title"
        android:layout_width="match_parent" android:layout_height="wrap_content"
        android:textSize="26dp"
        android:fontFamily="sans-serif-medium" android:textColor="@color/card_text_primary"
        android:singleLine="true" android:ellipsize="end" android:textAlignment="viewStart"
        android:includeFontPadding="false" android:text="--" />
    <!-- C1.Medium -->
    <TextView android:id="@+id/card_sub"
        android:layout_width="match_parent" android:layout_height="wrap_content"
        android:layout_marginTop="8dp"
        android:textSize="22dp" android:fontFamily="sans-serif-medium"
        android:textColor="@color/card_text_secondary"
        android:singleLine="true" android:ellipsize="end" android:textAlignment="viewStart"
        android:includeFontPadding="false" android:text="--" />
  </LinearLayout>

  <!-- divider: TextView, not View (View is not allowed in RemoteViews on API 28) -->
  <TextView android:layout_width="1dp" android:layout_height="48dp"
      android:layout_marginStart="20dp" android:layout_marginEnd="20dp"
      android:background="@color/card_divider" />

  <!-- Climate card: two ImageButtons here (Cooler / Warmer), each >= 64 x 64 dp,
       setOnClickPendingIntent per button; card body opens the app. -->
  <!-- L3-sized numeral -->
  <TextView android:id="@+id/card_value"
      android:layout_width="wrap_content" android:layout_height="wrap_content"
      android:textSize="40dp" android:fontFamily="sans-serif-medium"
      android:textColor="@color/card_text_primary" android:text="--" />
</LinearLayout>
```

Text sizes are in dp, not sp, like the stock px sizes (no font scaling; 1 dp = 1 px
here). Stock line heights are 36 / 30 px (`android:lineHeight` is API 28 and may be
set in the XML).

### Provider behaviour

- `onUpdate`/`onEnabled`/`onReceive(ACTION_APPWIDGET_UPDATE)` → build views from cached
  data and `updateAppWidget(new ComponentName(ctx, FuelWidget.class), views)`.
- Data changes → the same call from Drive Assist's service, at most 1 Hz.
- Body tap → `PendingIntent.getActivity` into Drive Assist. Climate buttons →
  `PendingIntent.getBroadcast` to a receiver in Drive Assist. The launcher adds no
  driving lock, so buttons must be safe to press while driving.
- `values-fr/`, `values-ar/` strings; Western vs Arabic-Indic digits decided
  explicitly.

### Owner test steps (car parked in P; nothing here needs adb input)

| # | Step | Pass |
|---|---|---|
| T1 | After the WL overlay is enabled: does the home screen flicker/relaunch? Long-press a card → panel lists **Tyre pressure** | Overlay picked up without reboot. If not listed, reboot once and retry — tells us whether overlay changes need a launcher restart |
| T2 | Panel order: Tyre pressure appears in whitelist order, among the unbound tiles | §1 ordering |
| T3 | Tap the Tyre pressure tile → card appended at the end of the row; scroll the row | Renders at 432 × 144; note what it shows on a petrol car |
| T4 | Put the car in D (foot on brake) while in edit mode, and try a long-press in D | Edit mode closes; long-press gives the "park gear" toast |
| T5 | With a Drive Assist card placed, let the system switch day/night (whatever control the car offers, or dusk) | Card reappears within ~1 s with the right colours, no blank card |
| T6 | Remove the overlay (`pm uninstall com.coolray.overlay.launcher.whitelist`, parked) | Tyre-pressure / Drive Assist cards disappear from row and panel. Stock cards unaffected. Re-enabling does not bring the cards back |
| T7 | Update Drive Assist (reinstall APK) with its card placed | Card survives the update |
| T8 | Tap a Drive Assist card, then each Climate button | Opens Drive Assist / changes setpoint; no launcher restriction |
| T9 | System language Arabic: row order, delete-badge corner, drag-to-reorder direction, scroll start with ≥5 cards, digits shown by the Flyme clock; then French: ellipsis on the longest strings | Record what mirrors and what doesn't |
| T10 | Edit mode → "Reset" | Row back to the stock cards (restores the three cards removed at 11:38) |

## Unverified

- The overlay-change → launcher relaunch path (T1, T6). **Partly measured
  2026-09-25:** enabling the WL overlay did relaunch the launcher's activities.
  The app drawer (`AppListActivity`, open at the time) crashed restoring a Cloud
  plugin fragment it cannot class-load (stock bug, details in
  `overlays/launcher-whitelist/README.md`). The process restarted within ~7 s,
  but the home task stayed empty until the next Home press. After that Home
  press the edit panel listed the new entries with **no force-stop**: the owner
  added the tyre-pressure card and the `drive-card` gear/drive-mode card at
  17:33, and both render live at 432 × 144 in the night theme. The tyre card shows
  four pressures in kPa on this petrol car (answers T3).
- A vertical drag on the panel as a second way into edit mode, and its gear check.
- What the Settings edit dialog contains.
- RTL behaviour of the drag/reorder animation and the scroll start.
- Stopped-state delivery of the first `APPWIDGET_UPDATE`.
- The press-shrink scale value (computed at runtime in `WidgetConstants$AnimParams`).
