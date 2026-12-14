package ca.pkay.rcloneexplorer.feature.explorer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class FileComparatorsTest {
    private static File entry(String name, boolean directory, long size, long time) {
        return new File(name) {
            @Override public boolean isDirectory() { return directory; }
            @Override public long length() { return size; }
            @Override public long lastModified() { return time; }
        };
    }

    private final File a = entry("alpha", true, 0, 50);
    private final File b = entry("Bravo", true, 0, 10);
    private final File c = entry("charlie", false, Long.MAX_VALUE, 20);
    private final File d = entry("Delta", false, 1, 30);

    private void assertOrder(Comparator<File> comparator, File... expected) {
        List<File> files = new ArrayList<>(Arrays.asList(d, b, c, a));
        Collections.sort(files, comparator);
        assertEquals(Arrays.asList(expected), files);
    }

    @Test public void nameSortIgnoresCaseWithinEachGroup() {
        assertOrder(new FileComparators.SortFileAlphaAscending(), a, b, c, d);
        assertOrder(new FileComparators.SortFileAlphaDescending(), b, a, d, c);
    }

    @Test public void sizeSortKeepsFoldersAlphabeticalInBothDirections() {
        assertOrder(new FileComparators.SortFileSizeAscending(), a, b, d, c);
        assertOrder(new FileComparators.SortFileSizeDescending(), a, b, c, d);
    }

    @Test public void timeSortOrdersFoldersByTimeToo() {
        assertOrder(new FileComparators.SortFileModTimeAscending(), b, a, c, d);
        assertOrder(new FileComparators.SortFileModTimeDescending(), a, b, d, c);
    }

    @Test public void equalKeysRemainTied() {
        File other = entry("DELTA", false, 1, 30);
        assertEquals(0, new FileComparators.SortFileAlphaAscending().compare(d, other));
        assertEquals(0, new FileComparators.SortFileSizeDescending().compare(d, other));
        assertEquals(0, new FileComparators.SortFileModTimeAscending().compare(d, other));
    }
}
