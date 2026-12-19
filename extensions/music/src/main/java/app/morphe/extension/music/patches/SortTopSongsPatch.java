/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class SortTopSongsPatch {

    private static final Pattern PLAY_COUNT_PATTERN =
            Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*([KMB])?\\s+plays", Pattern.CASE_INSENSITIVE);

    private static final String BUTTON_TAG = "morphe_sort_top_songs_button";
    private static final String TOP_SONGS_TITLE = "Top songs";
    private static boolean diagnosticShown;

    /**
     * Injection point. Sorts the renderers of the artist "Top songs" shelf
     * (and the full "Top songs" page, which is the same shelf renderer)
     * by the play count shown on each item, descending. Play counts are
     * abbreviated ("385K plays"), so the order is approximate and ties keep
     * the server order (stable sort).
     *
     * A shelf is only sorted when at least three items show a play count
     * and at least three quarters of its items do, so other shelves are
     * left alone. Items without a play count (dividers, buttons) keep
     * their relative order at the end instead of blocking the sort.
     */
    public static List<?> sortTopSongs(List<?> items, Object shelf) {
        try {
            // The full page button must not depend on the items parsing:
            // it is matched by the toolbar title text only.
            ensureToolbarSortButton();

            if (items == null || items.size() < 3) {
                return items;
            }

            Map<Object, Long> playCounts = new IdentityHashMap<>();
            for (Object item : items) {
                Long playCount = findPlayCount(item);
                if (playCount != null) {
                    playCounts.put(item, playCount);
                }
            }
            Log.i("SortTopSongs", "sortTopSongs: parsed " + playCounts.size() + "/"
                    + items.size() + " setting=" + Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get()
                    + (items.isEmpty() ? "" : " firstClass=" + items.get(0).getClass().getName()));
            if (!diagnosticShown && items.size() >= 3) {
                diagnosticShown = true;
                android.app.Activity activity = Utils.getActivity();
                if (activity != null) {
                    final int parsedCount = playCounts.size();
                    final int totalCount = items.size();
                    final String firstCls = items.get(0).getClass().getSimpleName();
                    activity.runOnUiThread(() -> Toast.makeText(activity,
                            "Sort hook: parsed " + parsedCount + "/" + totalCount
                                    + " (" + firstCls + "), setting "
                                    + Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get(),
                            Toast.LENGTH_LONG).show());
                }
            }
            if (playCounts.size() < 3 || playCounts.size() * 4 < items.size() * 3) {
                return items;
            }
            if (!Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get()) {
                return items;
            }

            List<Object> sorted = new ArrayList<>(items);
            Collections.sort(sorted, (a, b) -> {
                Long countA = playCounts.get(a);
                Long countB = playCounts.get(b);
                if (countA == null && countB == null) {
                    return 0;
                }
                if (countA == null) {
                    return 1;
                }
                if (countB == null) {
                    return -1;
                }
                return Long.compare(countB, countA);
            });
            return sorted;
        } catch (Exception ex) {
            Logger.printException(() -> "sortTopSongs failure", ex);
            return items;
        }
    }

    /**
     * Injection point. Adds a sort toggle button to the "Top songs" shelf
     * header. The container is cleared on every bind, so this runs after
     * each bind and dedupes by tag. Tapping flips the setting; the list
     * re-sorts when the page is reopened.
     */
    /**
     * Injection point. Called at entry of the detail page toolbar presenter
     * bind (`iuf.hd` in YTM 9.35.54). Posts to run right after `setText()`
     * completes, then places the Sort button at index 0 inside `menu_layout`
     * (horizontal LinearLayout, left of the search icon).
     */
    public static void onDetailToolbarBound(View toolbarView, TextView title) {
        if (toolbarView == null) {
            return;
        }
        toolbarView.post(() -> applyDetailToolbarButton(toolbarView, title));
    }

    private static void applyDetailToolbarButton(View toolbarView, TextView title) {
        try {
            if (!(toolbarView instanceof ViewGroup)) {
                return;
            }
            ViewGroup toolbar = (ViewGroup) toolbarView;
            String titleText = (title != null && title.getText() != null)
                    ? title.getText().toString().trim() : "";
            boolean isTopSongs = TOP_SONGS_TITLE.contentEquals(titleText);
            Log.i("SortTopSongs", "onDetailToolbarBound: title=\"" + titleText + "\" isTopSongs=" + isTopSongs);

            ViewGroup target = null;
            int menuLayoutId = toolbar.getResources().getIdentifier(
                    "menu_layout", "id", toolbar.getContext().getPackageName());
            if (menuLayoutId != 0) {
                View found = toolbar.findViewById(menuLayoutId);
                if (found instanceof ViewGroup) {
                    target = (ViewGroup) found;
                }
            }
            View existing = toolbar.findViewWithTag(BUTTON_TAG);
            if (!isTopSongs) {
                if (existing != null && existing.getParent() instanceof ViewGroup) {
                    ((ViewGroup) existing.getParent()).removeView(existing);
                }
                return;
            }
            if (existing != null) {
                return;
            }
            int color = (title != null) ? title.getCurrentTextColor() : 0xFFFFFFFF;
            TextView button = makeSortButton(toolbar.getContext(), color);
            if (target instanceof LinearLayout) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.CENTER_VERTICAL;
                target.addView(button, 0, lp);
                Log.i("SortTopSongs", "onDetailToolbarBound: added Sort button to menu_layout");
            } else {
                float density = toolbar.getContext().getResources().getDisplayMetrics().density;
                toolbar.addView(button, makeToolbarLayoutParams(toolbar, (int) (52 * density)));
                Log.i("SortTopSongs", "onDetailToolbarBound: added Sort button to toolbar (fallback)");
            }
        } catch (Exception ex) {
            Log.e("SortTopSongs", "onDetailToolbarBound failure", ex);
            Logger.printException(() -> "onDetailToolbarBound failure", ex);
        }
    }

    public static void onShelfHeaderBound(ViewGroup iconLinks, TextView title) {
        try {
            ensureToolbarSortButton();
            if (iconLinks == null || title == null || title.getText() == null
                    || !TOP_SONGS_TITLE.contentEquals(title.getText().toString().trim())) {
                return;
            }
            if (iconLinks.findViewWithTag(BUTTON_TAG) != null) {
                return;
            }
            TextView button = makeSortButton(iconLinks.getContext(), title.getCurrentTextColor());
            iconLinks.addView(button);
        } catch (Exception ex) {
            Logger.printException(() -> "onShelfHeaderBound failure", ex);
        }
    }

    /**
     * Adds the sort toggle button to the full "Top songs" page toolbar.
     *
     * The toolbar is a real support Toolbar subclass, but its title
     * accessor cannot be reflected by name: R8 renames Toolbar.getTitle
     * (to h() in both 9.35.54 and 9.50.51), so a getMethod("getTitle")
     * lookup always throws. The title is a TextView child of the toolbar
     * instead, so match on that text. The title may be set after the
     * items load, so retry a few times, and drop the button again if the
     * toolbar later shows another title.
     */
    private static void ensureToolbarSortButton() {
        try {
            android.app.Activity activity = Utils.getActivity();
            if (activity == null || activity.getWindow() == null) {
                return;
            }
            View decor = activity.getWindow().getDecorView();
            for (long delay : new long[]{0, 400, 1200, 3000}) {
                decor.postDelayed(() -> {
                    try {
                        updateToolbarSortButton(decor);
                    } catch (Exception ex) {
                        Logger.printException(() -> "ensureToolbarSortButton failure", ex);
                    }
                }, delay);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "ensureToolbarSortButton failure", ex);
        }
    }

    private static void updateToolbarSortButton(View view) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        if (view.getClass().getSimpleName().endsWith("Toolbar")) {
            TextView title = findTitleTextView(group);
            boolean isTopSongs = title != null && title.getText() != null
                    && TOP_SONGS_TITLE.contentEquals(title.getText().toString().trim());
            View existing = group.findViewWithTag(BUTTON_TAG);
            if (!isTopSongs) {
                if (existing != null) {
                    group.removeView(existing);
                }
            } else if (existing == null) {
                TextView button = makeSortButton(group.getContext(), title.getCurrentTextColor());
                // Toolbar lays out custom children like a FrameLayout.
                // Sit at the end, left of the search menu icon.
                float density = group.getContext().getResources().getDisplayMetrics().density;
                group.addView(button, makeToolbarLayoutParams(group, (int) (52 * density)));
            }
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            updateToolbarSortButton(group.getChildAt(i));
        }
    }

    private static TextView findTitleTextView(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView && !BUTTON_TAG.equals(child.getTag())) {
                CharSequence text = ((TextView) child).getText();
                if (text != null && TOP_SONGS_TITLE.contentEquals(text.toString().trim())) {
                    return (TextView) child;
                }
            }
            if (child instanceof ViewGroup) {
                TextView found = findTitleTextView((ViewGroup) child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The support Toolbar converts foreign LayoutParams and drops their
     * gravity, which parks the button at the start behind the title.
     * Build the Toolbar's own LayoutParams reflectively (its class is
     * obfuscated in the app, so find it from an existing child) and set
     * its gravity field, the only int field declared on it.
     */
    private static ViewGroup.LayoutParams makeToolbarLayoutParams(ViewGroup toolbar, int marginEnd) {
        try {
            for (int i = 0; i < toolbar.getChildCount(); i++) {
                ViewGroup.LayoutParams childParams = toolbar.getChildAt(i).getLayoutParams();
                if (childParams == null) {
                    continue;
                }
                Class<?> paramsClass = childParams.getClass();
                // Obfuscated in the app; identify it by shape instead:
                // a MarginLayoutParams subclass declaring its own int
                // field (the gravity), unlike framework params classes.
                boolean hasOwnIntField = false;
                for (Field field : paramsClass.getDeclaredFields()) {
                    if (field.getType() == int.class && !Modifier.isStatic(field.getModifiers())) {
                        hasOwnIntField = true;
                    }
                }
                if (!hasOwnIntField
                        || !(childParams instanceof ViewGroup.MarginLayoutParams)
                        || paramsClass.getName().startsWith("android.")) {
                    continue;
                }
                java.lang.reflect.Constructor<?> constructor = paramsClass.getConstructor(int.class, int.class);
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) constructor.newInstance(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                for (Field field : paramsClass.getDeclaredFields()) {
                    if (field.getType() == int.class && !Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        field.setInt(params, Gravity.END | Gravity.CENTER_VERTICAL);
                    }
                }
                params.setMarginEnd(marginEnd);
                return params;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "makeToolbarLayoutParams failure", ex);
        }
        android.widget.FrameLayout.LayoutParams fallback =
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.END | Gravity.CENTER_VERTICAL);
        fallback.setMarginEnd(marginEnd);
        return fallback;
    }

    private static TextView makeSortButton(android.content.Context context, int textColor) {
        TextView button = new TextView(context);
        button.setTag(BUTTON_TAG);
        button.setText("Sort");
        button.setTextSize(14);
        button.setTextColor(textColor);
        int pad = (int) (12 * context.getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad / 2, pad, pad / 2);
        button.setOnClickListener(v -> {
            boolean enabled = !Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get();
            Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.save(enabled);
            Toast.makeText(v.getContext(),
                    enabled ? "Top songs sort on - reopen the page"
                            : "Top songs sort off - reopen the page",
                    Toast.LENGTH_SHORT).show();
        });
        return button;
    }

    /**
     * Finds the play count text of one shelf item.
     *
     * The item is a musicResponsiveListItemRenderer proto. Its play count
     * sits in a flex column, which is an extension message: item ->
     * flex/fixed column list -> column extension holder -> extension map
     * -> column -> formatted text -> runs list -> run -> text string.
     * That string is nine levels down, so a breadth-first scan of the
     * whole item (menu, thumbnail and navigation subtrees included)
     * exhausts any sane object budget on shallower nodes before ever
     * reaching it.
     *
     * Instead walk depth-first, but only into the subtrees that can hold
     * the count: the item's list fields (the columns) and its formatted
     * text fields. Inside those, check an object's own strings before
     * descending, then list/map fields, then the rest, so a run's text
     * is seen before its navigation endpoint. Play count text may be
     * split across runs ("31M" + " plays"), so short strings are also
     * checked joined with the previous short string; long strings
     * (tracking params, urls) are skipped so they cannot break the join.
     */
    static Long findPlayCount(Object item) {
        if (item == null) {
            return null;
        }
        List<String> strings = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        collectStrings(item, true, 0, visited, strings);
        String previous = null;
        for (String text : strings) {
            Matcher matcher = PLAY_COUNT_PATTERN.matcher(text);
            if (matcher.find()) {
                return parsePlayCount(matcher.group(1), matcher.group(2));
            }
            if (previous != null) {
                matcher = PLAY_COUNT_PATTERN.matcher(previous + text);
                if (matcher.find()) {
                    return parsePlayCount(matcher.group(1), matcher.group(2));
                }
            }
            previous = text;
        }
        return null;
    }

    private static final int MAX_SCAN_DEPTH = 20;
    private static final int MAX_SCAN_OBJECTS = 20000;
    private static final int MAX_TEXT_LENGTH = 64;

    private static void collectStrings(Object obj, boolean isItemRoot, int depth,
                                       Set<Object> visited, List<String> strings) {
        if (obj == null || depth > MAX_SCAN_DEPTH || visited.size() > MAX_SCAN_OBJECTS) {
            return;
        }
        if (obj instanceof String) {
            String text = (String) obj;
            if (text.length() <= MAX_TEXT_LENGTH) {
                strings.add(text);
            }
            return;
        }
        if (!visited.add(obj)) {
            return;
        }
        if (obj instanceof Iterable) {
            for (Object element : (Iterable<?>) obj) {
                collectStrings(element, false, depth + 1, visited, strings);
            }
            return;
        }
        if (obj instanceof Map) {
            for (Object value : ((Map<?, ?>) obj).values()) {
                collectStrings(value, false, depth + 1, visited, strings);
            }
            return;
        }
        if (obj.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(obj);
            for (int i = 0; i < length; i++) {
                collectStrings(java.lang.reflect.Array.get(obj, i), false, depth + 1, visited, strings);
            }
            return;
        }
        Class<?> clazz = obj.getClass();
        String className = clazz.getName();
        if (className.startsWith("java.") || className.startsWith("android.")
                || className.startsWith("androidx.") || clazz.isArray() || clazz.isEnum()) {
            return;
        }

        List<Object> listValues = new ArrayList<>();
        List<Object> otherValues = new ArrayList<>();
        boolean hasOwnString = false;
        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(obj);
                    if (value == null) {
                        continue;
                    }
                    if (value instanceof String) {
                        // Own strings first, before any subtree.
                        if (!((String) value).isEmpty()) {
                            hasOwnString = true;
                        }
                        collectStrings(value, false, depth + 1, visited, strings);
                    } else if (value instanceof Iterable || value instanceof Map) {
                        listValues.add(value);
                    } else if (!isItemRoot || isFormattedText(value) || hasMapField(value)) {
                        // At the item root, only formatted text fields are
                        // followed; menu, thumbnail and navigation fields
                        // cannot hold the play count and are pruned.
                        otherValues.add(value);
                    }
                } catch (Exception ignored) {
                    // Inaccessible field, skip it.
                }
            }
        }
        for (Object value : listValues) {
            collectStrings(value, false, depth + 1, visited, strings);
        }
        for (Object value : otherValues) {
            // An object that already carries its own text (a text run)
            // keeps its navigation endpoint in the extension map; those
            // strings would only break split-run joins, so skip it.
            if (hasOwnString && hasMapField(value)) {
                continue;
            }
            collectStrings(value, false, depth + 1, visited, strings);
        }
    }

    private static boolean hasMapField(Object value) {
        for (Class<?> current = value.getClass(); current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())
                        && Map.class.isAssignableFrom(field.getType())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A formatted text proto holds a runs list and a simple text string.
     */
    private static boolean isFormattedText(Object value) {
        boolean hasList = false;
        boolean hasString = false;
        for (Class<?> current = value.getClass(); current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (Iterable.class.isAssignableFrom(field.getType())) {
                    hasList = true;
                } else if (field.getType() == String.class) {
                    hasString = true;
                }
            }
        }
        return hasList && hasString;
    }

    private static Long parsePlayCount(String number, String suffix) {
        try {
            double value = Double.parseDouble(number.replace(',', '.'));
            if (suffix != null) {
                switch (Character.toUpperCase(suffix.charAt(0))) {
                    case 'K':
                        value *= 1_000;
                        break;
                    case 'M':
                        value *= 1_000_000;
                        break;
                    case 'B':
                        value *= 1_000_000_000;
                        break;
                    default:
                        break;
                }
            }
            return Math.round(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
