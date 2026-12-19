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
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public class SortTopSongsPatch {

    private static final Pattern PLAY_COUNT_PATTERN =
            Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*([KMB])?\\s+plays", Pattern.CASE_INSENSITIVE);

    private static final int MAX_SCAN_DEPTH = 10;
    private static final int MAX_SCAN_OBJECTS = 30000;

    /**
     * Injection point. Sorts the renderers of the artist "Top songs" shelf
     * by the play count shown on each item, descending. Play counts are
     * abbreviated ("385K plays"), so the order is approximate and ties keep
     * the server order (stable sort). Any other shelf, or a shelf where a
     * play count cannot be parsed for every item, is returned unchanged.
     */
    public static List<?> sortTopSongs(List<?> items, Object shelf) {
        try {
            if (items == null || items.size() < 2) {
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

            // A shelf where every item shows a play count is the Top songs
            // list. The full page has no shelf header, so put the sort
            // button in the page toolbar (matched by its title).
            ensureToolbarSortButton();

            if (!Settings.SORT_TOP_SONGS_BY_PLAY_COUNT.get()) {
                return items;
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

    /**
     * Adds the sort toggle button to the full "Top songs" page toolbar.
     * The toolbar title may be set after the items load, so retry a few
     * times. Only a toolbar titled "Top songs" gets the button, and the
     * button is removed again if that toolbar later shows another title.
     */
    private static void ensureToolbarSortButton() {
        try {
            android.app.Activity activity = Utils.getActivity();
            if (activity == null) {
                return;
            }
            View decor = activity.getWindow().getDecorView();
            for (long delay : new long[]{0, 500, 1500}) {
                decor.postDelayed(() -> {
                    try {
                        ViewGroup toolbar = findTopSongsToolbar(decor);
                        if (toolbar == null || toolbar.findViewWithTag(BUTTON_TAG) != null) {
                            return;
                        }
                        TextView button = makeSortButton(toolbar.getContext());
                        android.widget.LinearLayout.LayoutParams params =
                                new android.widget.LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT);
                        params.gravity = android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL;
                        toolbar.addView(button, params);
                    } catch (Exception ex) {
                        Logger.printException(() -> "ensureToolbarSortButton failure", ex);
                    }
                }, delay);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "ensureToolbarSortButton failure", ex);
        }
    }

    private static ViewGroup findTopSongsToolbar(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            if (view.getClass().getName().endsWith("Toolbar")) {
                try {
                    Object title = view.getClass().getMethod("getTitle").invoke(view);
                    if (title != null && "Top songs".contentEquals(title.toString().trim())) {
                        return group;
                    }
                    // Toolbar showing another page: drop a stale button.
                    View stale = group.findViewWithTag(BUTTON_TAG);
                    if (stale != null) {
                        group.removeView(stale);
                    }
                } catch (Exception ignored) {
                    // Not a title-bearing toolbar, keep searching.
                }
            }
            for (int i = 0; i < group.getChildCount(); i++) {
                ViewGroup found = findTopSongsToolbar(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static TextView makeSortButton(android.content.Context context) {
        TextView button = new TextView(context);
        button.setTag(BUTTON_TAG);
        button.setText("Sort");
        button.setTextSize(14);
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

    private static Long findPlayCount(Object item) {
        // Breadth-first with early exit: the item proto graph is huge
        // (menu, navigation endpoints, thumbnails) and a depth-first scan
        // that collects every string first burns its object budget in the
        // menu subtree before ever reaching the flex columns that hold the
        // play count text. BFS reaches the shallow text runs first, and
        // list fields (flex/fixed columns) are queued before other fields.
        // Play count text may be split across runs ("31M" + " plays"), so
        // each string is also checked joined with the previous one.
        java.util.ArrayDeque<Object[]> queue = new java.util.ArrayDeque<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        queue.add(new Object[]{item, 0});
        String previous = "";
        while (!queue.isEmpty() && visited.size() <= MAX_SCAN_OBJECTS) {
            Object[] entry = queue.poll();
            Object obj = entry[0];
            int depth = (Integer) entry[1];
            if (obj == null || depth > MAX_SCAN_DEPTH) {
                continue;
            }
            if (obj instanceof String) {
                String text = (String) obj;
                Matcher matcher = PLAY_COUNT_PATTERN.matcher(previous + " " + text);
                if (matcher.find()) {
                    return parsePlayCount(matcher.group(1), matcher.group(2));
                }
                previous = text;
                continue;
            }
            if (!visited.add(obj)) {
                continue;
            }
            if (obj instanceof Iterable) {
                for (Object element : (Iterable<?>) obj) {
                    queue.add(new Object[]{element, depth + 1});
                }
                continue;
            }
            if (obj instanceof Map) {
                for (Object value : ((Map<?, ?>) obj).values()) {
                    queue.add(new Object[]{value, depth + 1});
                }
                continue;
            }
            Class<?> clazz = obj.getClass();
            String className = clazz.getName();
            if (className.startsWith("java.") || className.startsWith("android.")
                    || className.startsWith("androidx.") || clazz.isArray() || clazz.isEnum()) {
                continue;
            }
            List<Object> listValues = new ArrayList<>();
            List<Object> otherValues = new ArrayList<>();
            for (Class<?> current = clazz; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        Object value = field.get(obj);
                        if (value instanceof Iterable) {
                            listValues.add(value);
                        } else if (value != null) {
                            otherValues.add(value);
                        }
                    } catch (Exception ignored) {
                        // Inaccessible field, skip it.
                    }
                }
            }
            for (Object value : listValues) {
                queue.add(new Object[]{value, depth + 1});
            }
            for (Object value : otherValues) {
                queue.add(new Object[]{value, depth + 1});
            }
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
}
