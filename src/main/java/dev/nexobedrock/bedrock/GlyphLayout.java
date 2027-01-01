package dev.nexobedrock.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.nexobedrock.pack.JavaPack;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One conversion. Reserve source characters before choosing any remapped position. */
final class GlyphLayout {
    private static final int FIRST = 0xE000;
    private static final int PREFERRED = 0xE200;
    private static final int LIMIT = 0xF900;
    private static final int MAX_CELL_SIZE = 256;

    record Glyph(String font, int sourceCodepoint, GlyphBitmap image, int overlayHeight) {
        String key() {
            return font + ":" + String.format(Locale.ROOT, "%04X", sourceCodepoint);
        }
    }

    record Placement(GlyphBitmap image, int target) {
        int width() {
            return Math.min(MAX_CELL_SIZE, image.width());
        }

        int height() {
            return Math.min(MAX_CELL_SIZE, image.height());
        }
    }

    private record Dimensions(int width, int height) {
        static Dimensions of(GlyphBitmap image) {
            return new Dimensions(Math.min(MAX_CELL_SIZE, image.width()), Math.min(MAX_CELL_SIZE, image.height()));
        }
    }

    // Classic chest overlays match the output character, including its size and adjustment.
    private record Visual(GlyphBitmap image, int overlayHeight, GuiOffsets.Offset offset) { }

    private final BitSet occupied = new BitSet(LIMIT);
    private final BitSet spaces = new BitSet(LIMIT);
    private final Map<Integer, List<Placement>> pages = new LinkedHashMap<>();
    private final Map<String, Integer> mappings = new LinkedHashMap<>();

    GlyphLayout(JavaPack pack, Collection<Glyph> glyphs, Map<String, GuiOffsets.Offset> offsets) {
        for (JsonObject font : pack.fonts().values()) reserve(font.getAsJsonArray("providers"));
        occupied.or(spaces);
        assign(glyphs, offsets);
    }

    static boolean isPrivateUse(int cp) {
        return cp >= FIRST && cp < LIMIT;
    }

    Map<String, Integer> mappings() {
        return mappings;
    }

    Map<Integer, List<Placement>> pages() {
        return pages;
    }

    private void reserve(JsonArray providers) {
        if (providers == null) return;
        for (JsonElement entry : providers) {
            if (!entry.isJsonObject()) continue;
            JsonObject provider = entry.getAsJsonObject();
            JsonArray rows = provider.getAsJsonArray("chars");
            if (rows != null) {
                for (JsonElement row : rows) {
                    if (row.isJsonPrimitive() && row.getAsJsonPrimitive().isString()) {
                        row.getAsString().codePoints().filter(GlyphLayout::isPrivateUse).forEach(occupied::set);
                    }
                }
            }
            JsonObject advances = provider.getAsJsonObject("advances");
            if (advances != null) {
                for (String key : advances.keySet()) {
                    key.codePoints().filter(GlyphLayout::isPrivateUse).forEach(spaces::set);
                }
            }
        }
    }

    private void assign(Collection<Glyph> glyphs, Map<String, GuiOffsets.Offset> offsets) {
        Map<Integer, Visual> direct = new LinkedHashMap<>();
        Map<Dimensions, Map<Visual, List<String>>> remapped = new LinkedHashMap<>();
        for (Glyph glyph : glyphs) {
            int source = glyph.sourceCodepoint();
            String key = glyph.key();
            var visual = new Visual(glyph.image(), glyph.overlayHeight(), offsets.get(key));
            if (isPrivateUse(source) && !spaces.get(source)) {
                Visual first = direct.putIfAbsent(source, visual);
                if (first == null) place(glyph.image(), source);
                if (first == null || first.equals(visual)) {
                    mappings.put(key, source);
                    continue;
                }
            }
            remapped.computeIfAbsent(Dimensions.of(glyph.image()), ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(visual, ignored -> new ArrayList<>()).add(key);
        }
        Map<Visual, Integer> aliases = new HashMap<>();
        // Preserve established allocations whenever they fit. Under pressure an existing
        // direct cell may be referenced, never redrawn or displaced, by an exact match.
        int needed = remapped.values().stream().mapToInt(Map::size).sum();
        if (needed > freeCells()) {
            direct.forEach((target, visual) -> aliases.putIfAbsent(visual, target));
        }
        assignRemapped(remapped.values(), aliases);
    }

    int freeCells() {
        return LIMIT - FIRST - occupied.cardinality();
    }

    private void assignRemapped(Collection<Map<Visual, List<String>>> groups, Map<Visual, Integer> aliases) {
        int nextPage = PREFERRED;
        for (Map<Visual, List<String>> group : groups) {
            int cell = 0;
            for (var alias : group.entrySet()) {
                Integer target = aliases.get(alias.getKey());
                if (target == null) {
                    if (cell == 0) nextPage = unusedPage(nextPage);
                    target = nextPage < LIMIT ? nextPage + cell : nextFreeCodepoint();
                    place(alias.getKey().image(), target);
                    cell = (cell + 1) % 256;
                }
                for (String key : alias.getValue()) mappings.put(key, target);
            }
        }
    }

    private int unusedPage(int start) {
        for (int page = start; page < LIMIT; page += 256) {
            int used = occupied.nextSetBit(page);
            if (used < 0 || used >= page + 256) return page;
        }
        return LIMIT;
    }

    private int nextFreeCodepoint() {
        int target = occupied.nextClearBit(PREFERRED);
        if (target < LIMIT) return target;
        target = occupied.nextClearBit(FIRST);
        if (target < PREFERRED) return target;
        throw new IllegalStateException("Sem codepoints Unicode livres suficientes para "
                + "converter glyphs sem colisões com os caracteres do pack.");
    }

    private void place(GlyphBitmap image, int target) {
        occupied.set(target);
        pages.computeIfAbsent(target >> 8, ignored -> new ArrayList<>()).add(new Placement(image, target));
    }
}
