package io.github.lukashornych.hole.idea.storage;

import com.intellij.openapi.components.RoamingType;
import com.intellij.openapi.components.State;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import org.jdom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Recent external folders: most recent first, no duplicates, at most ten, not roamed, and the state survives the XML
 * round trip.
 */
public class RecentExternalFoldersTest extends BasePlatformTestCase {

    public void testAddPutsTheFolderOnTopWithoutDuplicates() {
        final List<String> folders = RecentExternalFolders.added(List.of("/work/a", "/work/b"), "/work/c");
        assertEquals(List.of("/work/c", "/work/a", "/work/b"), folders);
        assertEquals("a re-used folder moves to the top", List.of("/work/b", "/work/c", "/work/a"),
            RecentExternalFolders.added(folders, "/work/b"));
        assertEquals("compared normalised", List.of("/work/b", "/work/a"),
            RecentExternalFolders.added(List.of("/work/a", "/work/b"), "/work/a/../b/"));
    }

    public void testEleventhFolderFallsOffTheEnd() {
        List<String> folders = List.of();
        for (int i = 1; i <= 11; i++) {
            folders = RecentExternalFolders.added(folders, "/work/f" + i);
        }
        assertEquals(RecentExternalFolders.MAX, folders.size());
        assertEquals("/work/f11", folders.get(0));
        assertEquals("/work/f2", folders.get(9));
    }

    public void testRemove() {
        assertEquals(List.of("/work/a"), RecentExternalFolders.removed(List.of("/work/a", "/work/b"), "/work/b"));
        assertEquals(List.of("/work/a"), RecentExternalFolders.removed(List.of("/work/a"), "/work/missing"));
    }

    public void testCleanSkipsInvalidAndBlankEntries() {
        assertEquals(List.of("/work/a", "/work/b"),
            RecentExternalFolders.clean(Arrays.asList("/work/a", null, " ", "/work/x/../b", "bad\u0000path", "/work/a")));
        assertEquals(List.of(), RecentExternalFolders.clean(null));
        final List<String> many = IntStream.range(0, 15).mapToObj(i -> "/work/f" + i).toList();
        assertEquals(RecentExternalFolders.MAX, RecentExternalFolders.clean(many).size());
    }

    public void testServiceAddRemoveAndStateRoundTrip() {
        final RecentExternalFolders service = RecentExternalFolders.getInstance();
        final RecentExternalFolders.FoldersState previous = service.getState();
        try {
            service.loadState(new RecentExternalFolders.FoldersState());
            service.add("/work/a");
            service.add("/work/b");
            final RecentExternalFolders.FoldersState before = service.getState();
            service.add("/work/a");
            assertEquals(List.of("/work/a", "/work/b"), service.list());
            assertEquals("the state list is replaced, never mutated", List.of("/work/b", "/work/a"), before.getFolders());
            service.remove("/work/b");
            assertEquals(List.of("/work/a"), service.list());

            final Element xml = XmlSerializer.serialize(service.getState());
            final RecentExternalFolders loaded = new RecentExternalFolders();
            loaded.loadState(XmlSerializer.deserialize(xml, RecentExternalFolders.FoldersState.class));
            assertEquals(List.of("/work/a"), loaded.list());

            final RecentExternalFolders.FoldersState nulls = new RecentExternalFolders.FoldersState();
            nulls.setFolders(null);
            loaded.loadState(nulls);
            assertEquals(List.of(), loaded.list());
            loaded.add("/work/c");
            assertEquals(List.of("/work/c"), loaded.list());
        } finally {
            service.loadState(previous);
        }
    }

    public void testStoredLocallyWithThePluginSettings() {
        final State state = RecentExternalFolders.class.getAnnotation(State.class);
        assertEquals("hole.xml", state.storages()[0].value());
        assertEquals(RoamingType.LOCAL, state.storages()[0].roamingType());
        assertEquals(new ArrayList<>(), new RecentExternalFolders.FoldersState().getFolders());
    }
}
