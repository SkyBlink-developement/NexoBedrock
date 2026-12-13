package dev.nexobedrock.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.nexobedrock.pack.JavaPack;
import dev.nexobedrock.util.Json;
import dev.nexobedrock.util.Names;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

/** Converts Java bitmap font providers into Bedrock's 16x16 Unicode glyph pages. */
public final class BedrockGlyphConverter {
    private static final int FIRST_SAFE_CODEPOINT = 0xE200;
    private static final int SAFE_PAGE_COUNT = 0xF9 - 0xE2;
    private static final int MAX_CELL_SIZE = 256;

    public record Result(Map<String, byte[]> pages, Map<String, Integer> codepoints,
                         List<String> warnings) {
        public Result {
            pages = Map.copyOf(pages);
            codepoints = Map.copyOf(codepoints);
            warnings = List.copyOf(warnings);
        }
    }

    private record Glyph(String font, int sourceCodepoint, BufferedImage image) {
    }

    private record SourceGlyph(String font, int codepoint) {
    }

    private record Dimensions(int width, int height) {
    }

    private record Placement(Glyph glyph, int target) {
    }

    private static final class Page {
        private final int cellWidth;
        private final int cellHeight;
        private final BufferedImage image;
        private int glyphCount;

        private Page(int cellWidth, int cellHeight) {
            this.cellWidth = cellWidth;
            this.cellHeight = cellHeight;
            int cellSize = Math.max(cellWidth, cellHeight);
            this.image = new BufferedImage(cellSize * 16, cellSize * 16,
                    BufferedImage.TYPE_INT_ARGB);
        }
    }

    public Result convert(JavaPack pack) {
        List<String> warnings = new ArrayList<>();
        List<Glyph> glyphs = readGlyphs(pack, warnings);
        glyphs.sort(Comparator.comparing(Glyph::font)
                .thenComparingInt(Glyph::sourceCodepoint));

        Map<SourceGlyph, Glyph> bySource = new LinkedHashMap<>();
        for (Glyph glyph : glyphs) {
            SourceGlyph key = new SourceGlyph(glyph.font(), glyph.sourceCodepoint());
            Glyph existing = bySource.putIfAbsent(key, glyph);
            if (existing != null && !samePixels(existing.image(), glyph.image())) {
                warnings.add("Codepoint U+%04X tem imagens conflitantes na fonte %s; "
                        .formatted(glyph.sourceCodepoint(), glyph.font()));
            }
        }

        Map<Dimensions, List<Glyph>> bySize = new LinkedHashMap<>();
        Map<Integer, List<Glyph>> directPages = new LinkedHashMap<>();
        Set<Integer> spaceCodepoints = sourceSpaceCodepoints(pack);
        Map<Integer, Glyph> directGlyphs = new LinkedHashMap<>();
        Map<String, Integer> directCodepoints = new LinkedHashMap<>();
        for (Glyph glyph : bySource.values()) {
            int source = glyph.sourceCodepoint();
            if (source >= 0xE000 && source < 0xF900
                    && !spaceCodepoints.contains(source)) {
                Glyph canonical = directGlyphs.putIfAbsent(source, glyph);
                if (canonical == null) {
                    directPages.computeIfAbsent(source >> 8, ignored -> new ArrayList<>())
                            .add(glyph);
                }
                if (canonical == null || samePixels(canonical.image(), glyph.image())) {
                    directCodepoints.put(glyph.font() + ":" + String.format("%04X", source),
                            source);
                    continue;
                }
            }
            Dimensions dimensions = new Dimensions(
                    Math.min(MAX_CELL_SIZE, glyph.image().getWidth()),
                    Math.min(MAX_CELL_SIZE, glyph.image().getHeight()));
            bySize.computeIfAbsent(dimensions, ignored -> new ArrayList<>()).add(glyph);
        }

        Map<Integer, List<Placement>> placements = new LinkedHashMap<>();
        Map<String, Integer> codepoints = new LinkedHashMap<>(directCodepoints);
        for (Map.Entry<Integer, List<Glyph>> entry : directPages.entrySet()) {
            for (Glyph glyph : entry.getValue()) {
                int target = glyph.sourceCodepoint();
                placements.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                        .add(new Placement(glyph, target));
                codepoints.put(glyph.font() + ":" + String.format("%04X", target), target);
            }
        }
        Set<Integer> occupied = sourceFontCodepoints(pack);
        Set<Integer> reservedPages = new HashSet<>();
        occupied.forEach(codepoint -> reservedPages.add(codepoint >> 8));
        int pageIndex = 0;
        for (Map.Entry<Dimensions, List<Glyph>> group : bySize.entrySet()) {
            List<Glyph> groupGlyphs = group.getValue();
            for (int start = 0; start < groupGlyphs.size(); start += 256) {
                while (pageIndex < SAFE_PAGE_COUNT
                        && reservedPages.contains((FIRST_SAFE_CODEPOINT >> 8) + pageIndex)) {
                    pageIndex++;
                }
                int end = Math.min(start + 256, groupGlyphs.size());
                for (int index = start; index < end; index++) {
                    Glyph glyph = groupGlyphs.get(index);
                    int target;
                    if (pageIndex < SAFE_PAGE_COUNT) {
                        target = FIRST_SAFE_CODEPOINT + pageIndex * 256 + index - start;
                    } else {
                        target = nextFreeCodepoint(occupied);
                    }
                    occupied.add(target);
                    placements.computeIfAbsent(target >> 8, ignored -> new ArrayList<>())
                            .add(new Placement(glyph, target));
                    codepoints.put(glyph.font() + ":"
                                    + String.format("%04X", glyph.sourceCodepoint()), target);
                }
                if (pageIndex < SAFE_PAGE_COUNT) pageIndex++;
            }
        }

        Map<String, byte[]> output = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<Placement>> entry : placements.entrySet()) {
            int cellSize = entry.getValue().stream().mapToInt(placement -> Math.max(
                    Math.min(MAX_CELL_SIZE, placement.glyph().image().getWidth()),
                    Math.min(MAX_CELL_SIZE, placement.glyph().image().getHeight()))).max().orElseThrow();
            Page page = new Page(cellSize, cellSize);
            Graphics2D graphics = page.image.createGraphics();
            graphics.setComposite(java.awt.AlphaComposite.Src);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            for (Placement placement : entry.getValue()) {
                Glyph glyph = placement.glyph();
                int cell = placement.target() & 0xFF;
                int width = Math.min(MAX_CELL_SIZE, glyph.image().getWidth());
                int height = Math.min(MAX_CELL_SIZE, glyph.image().getHeight());
                int x = (cell % 16) * cellSize + (cellSize - width) / 2;
                int y = (cell / 16) * cellSize + (cellSize - height) / 2;
                graphics.drawImage(glyph.image(), x, y, width, height, null);
            }
            graphics.dispose();
            output.put(String.format("font/glyph_%02X.png", entry.getKey()), png(page.image));
        }

        if (!output.isEmpty()) {
            warnings.add("Providers bitmap foram convertidos em páginas Bedrock E0-F8; "
                    + "as métricas Java de ascent/avanço não são reproduzidas exatamente.");
        }
        return new Result(output, codepoints, warnings);
    }

    private Set<Integer> sourceSpaceCodepoints(JavaPack pack) {
        Set<Integer> result = new HashSet<>();
        for (JsonObject font : pack.fonts().values()) {
            JsonArray providers = font.getAsJsonArray("providers");
            if (providers == null) continue;
            for (JsonElement entry : providers) {
                if (!entry.isJsonObject()) continue;
                JsonObject advances = entry.getAsJsonObject().getAsJsonObject("advances");
                if (advances != null) {
                    for (String key : advances.keySet()) {
                        key.codePoints().forEach(result::add);
                    }
                }
            }
        }
        return result;
    }

    private int nextFreeCodepoint(Set<Integer> occupied) {
        for (int codepoint = FIRST_SAFE_CODEPOINT;
             codepoint < FIRST_SAFE_CODEPOINT + SAFE_PAGE_COUNT * 256; codepoint++) {
            if (!occupied.contains(codepoint)) {
                return codepoint;
            }
        }
        // E0-E1 are also in the BMP private-use range. Keep E2-F8 first so
        // existing mappings stay stable unless the source pack fills those pages.
        for (int codepoint = 0xE000; codepoint < FIRST_SAFE_CODEPOINT; codepoint++) {
            if (!occupied.contains(codepoint)) {
                return codepoint;
            }
        }
        throw new IllegalStateException("Sem codepoints Unicode livres suficientes para "
                + "converter glyphs sem colisões com os caracteres do pack.");
    }

    private Set<Integer> sourceFontCodepoints(JavaPack pack) {
        Set<Integer> codepoints = new HashSet<>();
        for (JsonObject font : pack.fonts().values()) {
            JsonArray providers = font.getAsJsonArray("providers");
            if (providers == null) continue;
            for (JsonElement entry : providers) {
                if (!entry.isJsonObject()) continue;
                JsonObject provider = entry.getAsJsonObject();
                JsonArray rows = provider.getAsJsonArray("chars");
                if (rows != null) {
                    for (JsonElement row : rows) {
                        if (row.isJsonPrimitive() && row.getAsJsonPrimitive().isString()) {
                            row.getAsString().codePoints().filter(cp -> cp != 0)
                                    .forEach(codepoints::add);
                        }
                    }
                }
                JsonObject advances = provider.getAsJsonObject("advances");
                if (advances != null) {
                    for (String key : advances.keySet()) {
                        key.codePoints().forEach(codepoints::add);
                    }
                }
            }
        }
        return codepoints;
    }

    private List<Glyph> readGlyphs(JavaPack pack, List<String> warnings) {
        List<Glyph> result = new ArrayList<>();
        int[] skipped = {0};
        for (Map.Entry<String, JsonObject> font : pack.fonts().entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).toList()) {
            JsonArray providers = font.getValue().getAsJsonArray("providers");
            if (providers == null) {
                warnings.add("Fonte sem array providers: " + font.getKey());
                continue;
            }
            for (int index = 0; index < providers.size(); index++) {
                JsonElement element = providers.get(index);
                if (!element.isJsonObject()) continue;
                JsonObject provider = element.getAsJsonObject();
                if (!"bitmap".equals(string(provider, "type"))) {
                    String type = string(provider, "type");
                    if ("space".equals(type) || "reference".equals(type)) {
                        warnings.add("Provider %s[%d] (%s) não é bitmap; conversão visual ignorada"
                                .formatted(font.getKey(), index, type));
                    }
                    continue;
                }
                readBitmapProvider(pack, font.getKey(), index, provider, result, warnings,
                        skipped);
            }
        }
        if (skipped[0] > 0) {
            warnings.add("Ignorados %d caracteres bitmap fora da área privada de Unicode "
                    .formatted(skipped[0])
                    + "em fontes de HUD e plugins; fontes Nexo e Minecraft foram preservadas.");
        }
        return result;
    }

    private void readBitmapProvider(JavaPack pack, String fontKey, int index,
                                    JsonObject provider, List<Glyph> output,
                                    List<String> warnings, int[] skipped) {
        String rawFile = string(provider, "file");
        JsonArray chars = provider.getAsJsonArray("chars");
        if (rawFile == null || chars == null || chars.isEmpty()) {
            warnings.add("Bitmap provider incompleto: " + fontKey + "[" + index + "]");
            return;
        }
        boolean keepOrdinaryCharacters = fontKey.startsWith("nexo:")
                || fontKey.startsWith("minecraft:");
        int selected = 0;
        int total = 0;
        for (JsonElement row : chars) {
            if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) continue;
            String text = row.getAsString();
            total += (int) text.codePoints().filter(codepoint -> codepoint != 0).count();
            selected += (int) text.codePoints().filter(codepoint -> codepoint != 0
                    && (keepOrdinaryCharacters || isPrivateUse(codepoint))).count();
        }
        skipped[0] += total - selected;
        if (selected == 0) {
            return;
        }
        String textureKey = Names.normalizeKey(rawFile, "minecraft");
        if (textureKey == null) {
            warnings.add("Caminho de bitmap inválido: " + rawFile);
            return;
        }
        String path = Names.pathOf(textureKey);
        if (path.startsWith("textures/")) {
            textureKey = Names.namespaceOf(textureKey) + ":" + path.substring("textures/".length());
        }
        byte[] bytes = pack.texture(textureKey);
        if (bytes == null) {
            warnings.add("Textura de fonte ausente: " + textureKey + " (" + fontKey + ")");
            return;
        }
        BufferedImage sheet;
        try {
            sheet = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException exception) {
            warnings.add("PNG de fonte inválido: " + textureKey);
            return;
        }
        if (sheet == null || sheet.getWidth() < 1 || sheet.getHeight() < 1) {
            warnings.add("PNG de fonte inválido: " + textureKey);
            return;
        }

        List<String> rows = new ArrayList<>();
        for (JsonElement row : chars) {
            if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) {
                warnings.add("Linha chars inválida: " + fontKey + "[" + index + "]");
                return;
            }
            rows.add(row.getAsString());
        }
        int columns = rows.getFirst().codePointCount(0, rows.getFirst().length());
        if (columns == 0 || rows.stream().anyMatch(row ->
                row.codePointCount(0, row.length()) != columns)
                || sheet.getWidth() % columns != 0 || sheet.getHeight() % rows.size() != 0) {
            warnings.add("Grade bitmap incompatível com chars: " + fontKey + "[" + index + "]");
            return;
        }

        int cellWidth = sheet.getWidth() / columns;
        int cellHeight = sheet.getHeight() / rows.size();
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            String row = rows.get(rowIndex);
            int column = 0;
            for (int offset = 0; offset < row.length();) {
                int codepoint = row.codePointAt(offset);
                if (codepoint != 0
                        && (keepOrdinaryCharacters || isPrivateUse(codepoint))) {
                    BufferedImage glyph = sheet.getSubimage(column * cellWidth,
                            rowIndex * cellHeight, cellWidth, cellHeight);
                    output.add(new Glyph(fontKey, codepoint, copy(glyph)));
                }
                offset += Character.charCount(codepoint);
                column++;
            }
        }
    }

    private boolean isPrivateUse(int codepoint) {
        return codepoint >= 0xE000 && codepoint < 0xF900;
    }

    private boolean samePixels(BufferedImage first, BufferedImage second) {
        if (first.getWidth() != second.getWidth() || first.getHeight() != second.getHeight()) {
            return false;
        }
        for (int y = 0; y < first.getHeight(); y++) {
            for (int x = 0; x < first.getWidth(); x++) {
                if (first.getRGB(x, y) != second.getRGB(x, y)) return false;
            }
        }
        return true;
    }

    private BufferedImage copy(BufferedImage source) {
        BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.drawImage(source, 0, 0, null);
        graphics.dispose();
        return copy;
    }

    private byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not encode Bedrock glyph page", exception);
        }
    }

    private String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive()
                && element.getAsJsonPrimitive().isString() ? element.getAsString() : null;
    }
}
