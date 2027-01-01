package dev.nexobedrock.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.nexobedrock.TestFixtures;
import dev.nexobedrock.pack.JavaPack;
import dev.nexobedrock.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GlyphAllocationTest {
    private static final int BLUE = 0xff1133dd;
    private static final int RED = 0xffdd3311;

    @Test
    void collisionsInThePixelHashDoNotMergeDifferentImages() {
        var first = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        var second = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        first.setRGB(0, 0, BLUE);
        first.setRGB(1, 0, RED);
        second.setRGB(0, 0, BLUE + 1);
        second.setRGB(1, 0, RED - 31);
        var a = new GlyphBitmap(first);
        var b = new GlyphBitmap(second);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, b);
    }

    @Test
    void externalFontKeepsSheetPositionAfterSkippingTextAndEmptyCells() throws Exception {
        var grid = Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"test:textures/red.png",
                "chars":["A\\u0000","\\ue200\\ue201"]}]}
                """);
        var result = new BedrockGlyphConverter().convert(pack(Map.of("extra:sheet", grid)));
        assertEquals(Map.of("extra:sheet:E200", 0xe200, "extra:sheet:E201", 0xe201), result.codepoints());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Ignorados 1")));
        var page = ImageIO.read(new ByteArrayInputStream(result.pages().get("font/glyph_E2.png")));
        assertEquals(32, page.getHeight());
        assertEquals(RED, page.getRGB(2, 0));
    }

    @Test
    void conflictingFontsCanShareTheOnlyRemainingCellWithoutLosingTheirKeys() throws Exception {
        var fonts = Map.of("a:base", bitmap("red"), "b:badge", bitmap("blue"),
                "c:zoom", bitmap("copy"), "d:padding", reserveExcept(0xe210, 0xe211));

        var result = new BedrockGlyphConverter().convert(pack(fonts));

        assertEquals(Map.of("a:base:E210", 0xe210, "b:badge:E210", 0xe211,
                "c:zoom:E210", 0xe211), result.codepoints());
        assertEquals(1, result.pages().size());
        var page = ImageIO.read(new ByteArrayInputStream(result.pages().get("font/glyph_E2.png")));
        assertEquals(RED, page.getRGB(0, 4));
        assertEquals(0, page.getRGB(4, 4));
        assertEquals(BLUE, page.getRGB(5, 5));
        assertEquals(0, page.getRGB(7, 4));
        assertEquals(0, page.getRGB(8, 4));
        var label = Json.parseObject("""
                {"font":"b:badge","text":"\\ue210","extra":[{"font":"a:base","text":"\\ue210"},"\\ue210"]}
                """);
        var rewritten = new GlyphTextRewriter().rewriteByFont(label, result.codepoints()).getAsJsonObject();
        assertEquals("\ue211", rewritten.get("text").getAsString());
        assertEquals("\ue210", rewritten.getAsJsonArray("extra").get(0).getAsJsonObject().get("text").getAsString());
        assertEquals("\ue211", rewritten.getAsJsonArray("extra").get(1).getAsString());
    }

    @Test
    void reservedSpaceForcesBothAliasesOutOfTheSourceCell() throws Exception {
        var fonts = Map.of("a:icon", bitmap("blue"), "b:zoom", bitmap("copy"),
                "c:padding", reserveExcept(0xe000));

        var result = new BedrockGlyphConverter().convert(pack(fonts));

        assertEquals(Map.of("a:icon:E210", 0xe000, "b:zoom:E210", 0xe000), result.codepoints());
        assertEquals(Set.of("font/glyph_E0.png"), result.pages().keySet());
    }

    @Test
    void distinctImagesFailClosedWhenNoFreeCellsRemain() throws IOException {
        var pack = pack(Map.of("a:icon", bitmap("blue"), "b:other", bitmap("red"),
                "c:padding", reserveExcept(0xe211)));
        assertThrows(IllegalStateException.class, () -> new BedrockGlyphConverter().convert(pack));
    }

    @Test
    void remappedOverlaysKeepTheirOwnHeightAndOrdinaryGlyphsDoNotTriggerChestArt() throws Exception {
        var normal = bitmap("blue");
        var zoom = bitmap("blue");
        normal.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 40);
        zoom.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 80);
        var result = new BedrockGlyphConverter().convert(pack(Map.of(
                "a:base", bitmap("red"), "b:normal", normal, "c:zoom", zoom, "d:text", bitmap("copy"))));
        assertEquals(4, Set.copyOf(result.codepoints().values()).size());
    }

    @Test
    void fullPackCanReferenceAnAlreadyRenderedIdenticalDirectGlyph() throws IOException {
        var direct = bitmap("copy");
        direct.getAsJsonArray("providers").get(0).getAsJsonObject().getAsJsonArray("chars")
                .set(0, new JsonPrimitive("\ue211"));
        var fonts = Map.of("a:base", bitmap("red"), "b:badge", bitmap("blue"),
                "c:direct", direct, "d:padding", reserveExcept(0xe210, 0xe211));
        var converter = new BedrockGlyphConverter();
        assertEquals(Map.of("a:base:E210", 0xe210, "b:badge:E210", 0xe211,
                "c:direct:E211", 0xe211), converter.convert(pack(fonts)).codepoints());
        direct.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 40);
        assertThrows(IllegalStateException.class, () -> converter.convert(pack(fonts)));
    }

    @Test
    void directAliasesWithDifferentHeightsDoNotHideEachOthersOverlays(@TempDir Path temp) throws Exception {
        var normal = bitmap("blue");
        var zoom = bitmap("copy");
        normal.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 40);
        zoom.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 80);
        var pack = pack(Map.of("a:icon", normal, "b:zoom", zoom, "c:text", bitmap("blue")));
        var mappings = new BedrockGlyphConverter().convert(pack).codepoints();
        assertEquals(0xe210, mappings.get("a:icon:E210"));
        assertEquals(3, Set.copyOf(mappings.values()).size());
        assertEquals(2, new ChestGuiOverlayWriter().write(pack, mappings, new TextureStore(temp)).count());
    }

    @Test
    void aLaterSmallPageDoesNotInheritPixelsOrDimensionsFromThePreviousOne() throws Exception {
        var small = bitmap("blue");
        small.getAsJsonArray("providers").get(0).getAsJsonObject().getAsJsonArray("chars")
                .set(0, new JsonPrimitive("\ue311"));
        var result = new BedrockGlyphConverter().convert(pack(Map.of("a:large", bitmap("red"), "b:tiny", small)));
        var page = ImageIO.read(new ByteArrayInputStream(result.pages().get("font/glyph_E3.png")));
        assertEquals(32, page.getWidth());
        assertEquals(0, page.getRGB(0, 4));
        assertEquals(BLUE, page.getRGB(2, 2));
    }

    @Test
    void aChestAliasCanBeAdjustedIndependentlyAfterConversion(@TempDir Path temp) throws Exception {
        var badge = bitmap("blue");
        badge.getAsJsonArray("providers").get(0).getAsJsonObject().addProperty("height", 40);
        var pack = pack(Map.of("a:base", bitmap("red"), "b:badge", badge, "c:badge", badge));
        var adjustments = temp.resolve("gui-offsets.json");
        var offsets = GuiOffsets.load(adjustments);
        var converter = new BedrockGlyphConverter();
        var shared = converter.convert(pack).codepoints();
        assertEquals(shared.get("b:badge:E210"), shared.get("c:badge:E210"));
        var overlays = new ChestGuiOverlayWriter();
        assertEquals(1, overlays.write(pack, shared, new TextureStore(temp), offsets).count());
        offsets.save();
        var file = Json.readObject(adjustments);
        var entries = file.getAsJsonObject("guis");
        assertEquals(2, entries.size());
        entries.getAsJsonObject("c:badge:E210").addProperty("x", 5);
        Files.write(adjustments, Json.prettyBytes(file));
        var edited = GuiOffsets.load(adjustments);
        var split = converter.convert(pack, edited).codepoints();
        assertNotEquals(split.get("b:badge:E210"), split.get("c:badge:E210"));
        assertEquals(2, overlays.write(pack, split, new TextureStore(temp), edited).count());
        var directPack = pack(Map.of("b:badge", badge, "c:badge", badge));
        var direct = converter.convert(directPack, edited).codepoints();
        assertEquals(0xe210, direct.get("b:badge:E210"));
        assertNotEquals(direct.get("b:badge:E210"), direct.get("c:badge:E210"));
        assertEquals(2, overlays.write(directPack, direct, new TextureStore(temp), edited).count());
    }

    private static JsonObject bitmap(String texture) {
        return Json.parseObject("""
                {"providers":[{"type":"bitmap","file":"test:%s.png","chars":["\\ue210"]}]}
                """.formatted(texture));
    }

    private static JsonObject reserveExcept(Integer... free) {
        var available = Set.of(free);
        JsonObject advances = new JsonObject();
        for (int cp = 0xe000; cp < 0xf900; cp++) {
            if (!available.contains(cp)) advances.addProperty(Character.toString(cp), 1);
        }
        var space = new JsonObject();
        space.addProperty("type", "space");
        space.add("advances", advances);
        var providers = new JsonArray();
        providers.add(space);
        var font = new JsonObject();
        font.add("providers", providers);
        return font;
    }

    private static JavaPack pack(Map<String, JsonObject> fonts) throws IOException {
        return new JavaPack("test", "hash", Map.of(), Map.of(), fonts, Map.of(
                "test:red", TestFixtures.png(4, 4, RED),
                "test:blue", TestFixtures.png(2, 2, BLUE),
                "test:copy", TestFixtures.png(2, 2, BLUE)), Set.of(), List.of(), 0);
    }
}
