/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.view.View;
import android.view.ViewGroup;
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

@SuppressWarnings("unused")
public class SortTopSongsPatch {

    private static final Pattern PLAY_COUNT_PATTERN =
            Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*([KMB])?\\s+plays", Pattern.CASE_INSENSITIVE);

    private static final int MAX_SCAN_DEPTH = 7;
    private static final int MAX_SCAN_OBJECTS = 4000;

    /**
     * Injection point. Sorts the renderers of the artist "Top songs" shelf
     * by the play count shown on each item, descending. Play counts are
     * abbreviated ("385K plays"), so the order is approximate and ties keep
     * the server order (stable sort). Any other shelf, or a shelf where a
     * play count cannot be parsed for every item, is returned unchanged.
     */
    public static List<?> sortTopSongs(List<?> items, Object shelf) {
        try {
            if (!Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get() || items == null || items.size() < 2) {
                return items;
            }
            // The full "Top songs" page is a browse continuation whose shelf
            // carries no title (the header is separate), so title matching
            // cannot be required. Instead sort only shelves where every item
            // shows a play count.

            List<Object> sorted = new ArrayList<>(items);
            Map<Object, Long> playCounts = new IdentityHashMap<>();
            for (Object item : sorted) {
                Long playCount = findPlayCount(item);
                if (playCount == null) {
                    Logger.printDebug(() -> "Sort top songs: no play count on an item, not sorting shelf of " + sorted.size());
                    return items;
                }
                playCounts.put(item, playCount);
            }

            Collections.sort(sorted, (a, b) -> Long.compare(playCounts.get(b), playCounts.get(a)));
            return sorted;
        } catch (Exception ex) {
            Logger.printException(() -> "sortTopSongs failure", ex);
            return items;
        }
    }

    private static final String BUTTON_TAG = "morphe_sort_top_songs_button";

    /**
     * Injection point. Adds a sort toggle button to the "Top songs" shelf
     * header. The container is cleared on every bind, so this runs after
     * each bind and dedupes by tag. Tapping flips the setting; the list
     * re-sorts when the page is reopened.
     */
    public static void onShelfHeaderBound(ViewGroup iconLinks, TextView title) {
        try {
            if (iconLinks == null || title == null || title.getText() == null
                    || !"Top songs".contentEquals(title.getText().toString().trim())) {
                return;
            }
            if (iconLinks.findViewWithTag(BUTTON_TAG) != null) {
                return;
            }
            TextView button = new TextView(iconLinks.getContext());
            button.setTag(BUTTON_TAG);
            button.setText("Sort");
            button.setTextSize(14);
            int pad = (int) (12 * iconLinks.getContext().getResources().getDisplayMetrics().density);
            button.setPadding(pad, pad / 2, pad, pad / 2);
            button.setOnClickListener(v -> {
                boolean enabled = !Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get();
                Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.save(enabled);
                Toast.makeText(v.getContext(),
                        enabled ? "Top songs sort on - reopen the page"
                                : "Top songs sort off - reopen the page",
                        Toast.LENGTH_SHORT).show();
            });
            iconLinks.addView(button);
        } catch (Exception ex) {
            Logger.printException(() -> "onShelfHeaderBound failure", ex);
        }
    }

    private static Long findPlayCount(Object item) {
        // Play count text is split across runs ("31M" + " plays"), so search
        // the joined strings, not each string alone.
        String joined = String.join(" ", collectStrings(item));
        Matcher matcher = PLAY_COUNT_PATTERN.matcher(joined);
        if (matcher.find()) {
            return parsePlayCount(matcher.group(1), matcher.group(2));
        }
        return null;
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

    /**
     * Collects every string reachable from a proto renderer object.
     * Renderer classes are obfuscated, so fields are walked by reflection
     * instead of by name. Only app classes are entered; strings, lists and
     * maps are handled directly.
     */
    private static List<String> collectStrings(Object root) {
        List<String> strings = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        collectStrings(root, 0, visited, strings);
        return strings;
    }

    private static void collectStrings(Object obj, int depth, Set<Object> visited, List<String> out) {
        if (obj == null || depth > MAX_SCAN_DEPTH || visited.size() > MAX_SCAN_OBJECTS) {
            return;
        }
        if (obj instanceof String) {
            out.add((String) obj);
            return;
        }
        if (!visited.add(obj)) {
            return;
        }
        if (obj instanceof Iterable) {
            for (Object element : (Iterable<?>) obj) {
                collectStrings(element, depth + 1, visited, out);
            }
            return;
        }
        if (obj instanceof Map) {
            for (Object value : ((Map<?, ?>) obj).values()) {
                collectStrings(value, depth + 1, visited, out);
            }
            return;
        }

        Class<?> clazz = obj.getClass();
        String className = clazz.getName();
        if (className.startsWith("java.") || className.startsWith("android.")
                || className.startsWith("androidx.") || clazz.isArray() || clazz.isEnum()) {
            return;
        }

        for (Class<?> current = clazz; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    collectStrings(field.get(obj), depth + 1, visited, out);
                } catch (Exception ignored) {
                    // Inaccessible field, skip it.
                }
            }
        }
    }
}
