package io.github.x0b.safdav.xml;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import io.github.x0b.safdav.file.SafItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class XmlResponseSerializationTest {

    private static final class FakeItem implements SafItem {
        private final String name;
        private final boolean collection;
        private final String link;
        private final List<SafItem> children;

        FakeItem(String name, boolean collection, String link, List<SafItem> children) {
            this.name = name;
            this.collection = collection;
            this.link = link;
            this.children = children;
        }

        @Override public String getLink() { return link; }
        @Override public String getLastModified() { return "Mon, 14 Dec 2026 10:00:00 GMT"; }
        @Override public String getCreationDate() { return "2026-12-14T10:00:00Z"; }
        @Override public String getContentLength() { return collection ? "0" : "42"; }
        @Override public String getName() { return name; }
        @Override public String getContentType() { return collection ? "inode/directory" : "text/plain"; }
        @Override public boolean isCollection() { return collection; }
        @Override public String getETag() { return "etag-1"; }
        @Override public String getStatus() { return "HTTP/1.1 200 OK"; }
        @Override public long getLength() { return collection ? 0 : 42; }
        @Override public List<? extends SafItem> getChildren() { return children; }
        @Override public Uri getUri() { return null; }
    }

    @Test
    public void serializesFileMetadataAndEscapesDisplayName() {
        FakeItem file = new FakeItem("a&b <c> \"d\" 'e'", false, "file.txt",
                Collections.<SafItem>emptyList());

        String xml = new XmlResponseSerialization().propFindSerialize(file, "http://localhost:40404/");

        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus"));
        assertTrue(xml.contains("<D:href>http://localhost:40404/file.txt</D:href>"));
        assertTrue(xml.contains("<D:displayname>a&amp;b &lt;c&gt; &quot;d&quot; &apos;e&apos;</D:displayname>"));
        assertTrue(xml.contains("<D:getcontenttype>text/plain</D:getcontenttype>"));
        assertTrue(xml.contains("<D:getetag>etag-1</D:getetag>"));
        assertTrue(xml.contains("<D:getcontentlength>42</D:getcontentlength>"));
        assertTrue(xml.contains("<D:iscollection>0</D:iscollection>"));
        assertTrue(xml.contains("<D:resourcetype/>"));
        assertTrue(xml.endsWith("</D:multistatus>"));
    }

    @Test
    public void collectionAddsTrailingSlashAndIncludesOnlyDirectChildren() {
        FakeItem child = new FakeItem("child.txt", false, "child.txt",
                Collections.<SafItem>emptyList());
        FakeItem root = new FakeItem("root", true, "/",
                Collections.<SafItem>singletonList(child));

        String xml = new XmlResponseSerialization().propFindSerialize(root, "http://localhost:40404/files");

        assertTrue(xml.contains("<D:href>http://localhost:40404/files/</D:href>"));
        assertTrue(xml.contains("<D:href>http://localhost:40404/files/child.txt</D:href>"));
        assertTrue(xml.contains("<D:iscollection>1</D:iscollection>"));
        assertTrue(xml.contains("<D:resourcetype><D:collection/></D:resourcetype>"));
    }

    @Test
    public void nestedCollectionStopsAtRequestedDepth() {
        FakeItem grandChild = new FakeItem("grand.txt", false, "nested/grand.txt",
                Collections.<SafItem>emptyList());
        FakeItem nested = new FakeItem("nested", true, "nested/",
                Collections.<SafItem>singletonList(grandChild));
        FakeItem root = new FakeItem("root", true, "/",
                new ArrayList<>(Collections.<SafItem>singletonList(nested)));

        String xml = new XmlResponseSerialization().propFindSerialize(root, "http://localhost:40404/");

        assertTrue(xml.contains("<D:href>http://localhost:40404/nested/</D:href>"));
        assertFalse(xml.contains("grand.txt"));
    }

    @Test
    public void nullDisplayNameDoesNotProduceXmlNullLiteral() {
        FakeItem file = new FakeItem(null, false, "/unnamed",
                Collections.<SafItem>emptyList());

        String xml = new XmlResponseSerialization().propFindSerialize(file, "http://localhost:40404/");

        assertTrue(xml.contains("<D:displayname></D:displayname>"));
        assertFalse(xml.contains("null</D:displayname>"));
    }
}
