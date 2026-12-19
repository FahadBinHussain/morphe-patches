package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Synthetic mirror of the real proto shape (9.35.54 / 9.50.51):
 * responsive list item -> flex column list -> column proto (extension
 * holder) -> extension map -> column message -> formatted text ->
 * runs list -> run -> text. Play count runs are split ("385K" + " plays").
 */
public class SortTopSongsPatchTest {

    static class Run {
        String text;
        Map<String, Object> navigation = new HashMap<>();
        Run(String text) { this.text = text; }
    }

    static class FormattedText {
        List<Run> runs = new ArrayList<>();
        String simpleText = "";
        FormattedText(String... runTexts) {
            for (String runText : runTexts) {
                runs.add(new Run(runText));
            }
        }
    }

    static class ColumnMessage {
        FormattedText text;
        ColumnMessage(FormattedText text) { this.text = text; }
    }

    static class ExtensionHolder {
        Map<Object, Object> extensions = new HashMap<>();
    }

    static class ProtoBase {
        ExtensionHolder extensionHolder = new ExtensionHolder();
    }

    static class FlexColumn extends ProtoBase {
    }

    static class ResponsiveItem extends ProtoBase {
        FormattedText title;
        List<FlexColumn> flexColumns = new ArrayList<>();
        Object[] menuItems = new Object[0];
    }

    private static ResponsiveItem item(String title, String... subtitleRuns) {
        ResponsiveItem item = new ResponsiveItem();
        item.title = new FormattedText(title);
        FlexColumn column = new FlexColumn();
        column.extensionHolder.extensions.put("column",
                new ColumnMessage(new FormattedText(subtitleRuns)));
        item.flexColumns.add(column);
        return item;
    }

    @Test
    public void parsesSplitRunPlayCountThroughExtensionMap() {
        ResponsiveItem item = item("Feeling", "Bronik Beats", " • ", "1:13", " • ", "385K", " plays");
        assertEquals(Long.valueOf(385_000), SortTopSongsPatch.findPlayCount(item));
    }

    @Test
    public void parsesSingleRunPlayCount() {
        ResponsiveItem item = item("Running in the Night", "FM-84", " • ", "31M plays");
        assertEquals(Long.valueOf(31_000_000), SortTopSongsPatch.findPlayCount(item));
    }

    @Test
    public void noPlayCountReturnsNull() {
        ResponsiveItem item = item("Thoughts", "Bronik Beats", " • ", "2:07");
        assertNull(SortTopSongsPatch.findPlayCount(item));
    }
}
