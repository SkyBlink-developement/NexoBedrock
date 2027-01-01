package dev.nexobedrock.bedrock;

import com.google.gson.JsonObject;
import dev.nexobedrock.pack.JavaPack;
import dev.nexobedrock.util.Names;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/** Verify source keys and any shared target independently from the converter, after ZIP round-trip. */
final class GlyphPackAssertions {
    private GlyphPackAssertions() { }

    private record Cell(String texture, int columns, int rows, int x, int y, int overlayHeight) {
        int[] pixels(JavaPack pack) throws IOException {
            var image = ImageIO.read(new ByteArrayInputStream(pack.texture(texture)));
            int w = image.getWidth() / columns;
            int h = image.getHeight() / rows;
            int[] pixels = new int[w * h + 2];
            pixels[0] = w;
            pixels[1] = h;
            image.getRGB(w * x, h * y, w, h, pixels, 2, w);
            return pixels;
        }
    }

    private final Set<Integer> source = new HashSet<>();
    private final Set<Integer> advances = new HashSet<>();
    private final Map<String, Cell> expected = new HashMap<>();

    static void verify(JavaPack pack, Path archive) throws IOException {
        GlyphPackAssertions check = new GlyphPackAssertions();
        pack.fonts().forEach((font, json) -> {
            if (!json.has("providers")) return;
            for (var element : json.getAsJsonArray("providers")) {
                if (element.isJsonObject()) check.read(pack, font, element.getAsJsonObject());
            }
        });
        check.assertMappings(pack, archive);
    }

    private void read(JavaPack pack, String font, JsonObject provider) {
        if (provider.has("advances")) {
            provider.getAsJsonObject("advances").keySet().forEach(key ->
                    key.codePoints().forEach(advances::add));
        }
        if (!provider.has("chars")) return;
        boolean all = font.startsWith("nexo:") || font.startsWith("minecraft:");
        var rows = provider.getAsJsonArray("chars");
        var texture = texture(provider);
        for (int y = 0; y < rows.size(); y++) {
            int[] line = rows.get(y).getAsString().codePoints().toArray();
            for (int x = 0; x < line.length; x++) {
                int cp = line[x];
                if (cp == 0) continue;
                source.add(cp);
                if (texture == null || !pack.textures().containsKey(texture) || !(all || isPrivate(cp))) continue;
                int height = rows.size() == 1 && line.length == 1 && provider.has("height")
                        ? provider.get("height").getAsInt() : 0;
                expected.putIfAbsent(String.format(Locale.ROOT, "%s:%04X", font, cp),
                        new Cell(texture, line.length, rows.size(), x, y, height < 32 ? 0 : Math.min(height, 256)));
            }
        }
    }

    private void assertMappings(JavaPack pack, Path archive) throws IOException {
        var mappings = new GlyphMapLoader().load(archive);
        assertFalse(expected.isEmpty());
        assertEquals(expected.keySet(), mappings.keySet());
        var rewriter = new GlyphTextRewriter();
        Set<String> pages = new HashSet<>();
        Map<Integer, Cell> cells = new HashMap<>();
        Set<Integer> direct = new HashSet<>();
        for (var mapping : mappings.entrySet()) {
            String key = mapping.getKey();
            int target = mapping.getValue();
            int colon = key.lastIndexOf(':');
            int cp = Integer.parseInt(key.substring(colon + 1), 16);
            assertTrue(isPrivate(target), key);
            assertFalse(advances.contains(target), key);
            if (cp == target) direct.add(target);
            Cell cell = expected.get(key);
            Cell alias = cells.putIfAbsent(target, cell);
            if (alias != null && !alias.equals(cell)) {
                assertEquals(alias.overlayHeight(), cell.overlayHeight(), key);
                assertTrue(Arrays.equals(alias.pixels(pack), cell.pixels(pack)), key);
            }
            pages.add(String.format(Locale.ROOT, "font/glyph_%02X.png", target >> 8));
            var component = new JsonObject();
            component.addProperty("font", key.substring(0, colon));
            component.addProperty("text", Character.toString(cp));
            var rewritten = rewriter.rewriteByFont(component, mappings).getAsJsonObject();
            assertEquals(Character.toString(target), rewritten.get("text").getAsString(), key);
        }
        // A source cell can only be borrowed if its original owner still renders there.
        assertTrue(cells.keySet().stream().filter(source::contains).allMatch(direct::contains));
        try (var zip = new ZipFile(archive.toFile())) {
            assertEquals(pages, zip.stream().map(e -> e.getName())
                    .filter(name -> name.startsWith("font/glyph_")).collect(Collectors.toSet()));
        }
        source.addAll(advances);
        source.addAll(cells.keySet());
        System.out.printf("Real glyph pages=%d mappings=%d cells=%d remaining=%d maxHeapMiB=%d%n",
                pages.size(), expected.size(), cells.size(),
                6400 - source.stream().filter(GlyphPackAssertions::isPrivate).count(),
                Runtime.getRuntime().maxMemory() >> 20);
    }

    private static String texture(JsonObject provider) {
        if (!provider.has("file") || !provider.has("type")
                || !"bitmap".equals(provider.get("type").getAsString())) return null;
        String id = Names.normalizeKey(provider.get("file").getAsString(), "minecraft");
        return id == null ? null : id.replace(":textures/", ":");
    }

    private static boolean isPrivate(int cp) {
        return cp >= 0xe000 && cp <= 0xf8ff;
    }
}
