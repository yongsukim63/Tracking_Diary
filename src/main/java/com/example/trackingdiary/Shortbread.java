package com.example.trackingdiary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Shortbread 스키마의 타일을 OpenMapTiles 스키마 이름으로 바꿔 같은 스타일로 그릴 수 있게 한다. */
final class Shortbread {
    private final VectorTile source;
    private final Map<String, List<VectorTile.Feature>> layers = new HashMap<>();

    private Shortbread(VectorTile source) {
        this.source = source;
    }

    static VectorTile toOpenMapTiles(VectorTile tile) {
        Shortbread s = new Shortbread(tile);
        s.copy("land", "landcover", Shortbread::landcover);
        s.copy("land", "landuse", Shortbread::landuse);
        s.copy("sites", "landuse", Shortbread::landuse);
        s.copy("ocean", "water", kind -> "ocean");
        s.copy("water_polygons", "water", kind -> kind);
        s.copy("water_lines", "waterway", kind -> kind.equals("canal") ? "river" : kind);
        s.copy("water_lines_labels", "water_name", kind -> kind);
        s.copy("water_polygons_labels", "water_name", kind -> kind);
        s.copy("buildings", "building", kind -> kind);
        s.copy("boundaries", "boundary", kind -> kind);
        s.copy("streets", "transportation", Shortbread::road);
        s.copy("aerialways", "transportation", kind -> "aerialway");
        s.copy("street_labels", "transportation_name", Shortbread::road);
        s.copy("mountain_peaks", "mountain_peak", kind -> kind.equals("saddle") ? "saddle" : "peak");
        s.copy("place_labels", "place", Shortbread::place);
        s.copy("pois", "poi", kind -> kind);
        return VectorTile.of(s.layers);
    }

    /** @param toClass kind 값을 class 값으로 바꾼다. null이면 그 피처를 버린다. */
    private void copy(String from, String to, Function<String, String> toClass) {
        List<VectorTile.Feature> target = layers.computeIfAbsent(to, k -> new ArrayList<>());
        for (VectorTile.Feature f : source.layer(from)) {
            String type = toClass.apply(f.text("kind"));
            if (type == null) continue;
            Map<String, Object> tags = new HashMap<>(f.tags());
            tags.put("class", type);
            if (tags.get("name_ko") != null) tags.put("name:ko", tags.get("name_ko"));
            if (to.equals("place")) {
                double population = f.number("population", 0);
                // 주민이 적은 읍·면이 큰 도시처럼 보이지 않게 한다.
                if (type.equals("city") && population < 50_000) tags.put("class", "town");
                tags.put("rank", (int) Math.max(0, 10 - Math.log10(Math.max(1, population))));
            }
            target.add(new VectorTile.Feature(f.type(), tags, f.path()));
        }
    }

    private static String landcover(String kind) {
        return switch (kind) {
            case "forest" -> "wood";
            case "grass", "grassland", "meadow", "heath", "scrub", "park", "garden", "golf_course", "village_green",
                 "playground", "recreation_ground" -> "grass";
            case "farmland", "farmyard", "orchard", "vineyard", "allotments", "plant_nursery", "greenhouse_horticulture" -> "farmland";
            case "bare_rock", "scree", "shingle" -> "rock";
            case "swamp", "bog", "string_bog", "wet_meadow", "marsh" -> "wetland";
            case "sand", "beach" -> "sand";
            case "glacier" -> "ice";
            default -> null;
        };
    }

    private static String landuse(String kind) {
        return switch (kind) {
            case "residential", "industrial", "cemetery", "hospital" -> kind;
            case "commercial", "retail" -> "commercial";
            case "railway" -> "industrial";
            case "grave_yard" -> "cemetery";
            case "school", "college", "university" -> "school";
            case "danger_area" -> "military";
            default -> null;
        };
    }

    private static String road(String kind) {
        return switch (kind) {
            case "motorway", "trunk", "primary", "secondary", "tertiary", "service", "track" -> kind;
            case "unclassified", "residential", "living_street", "pedestrian", "busway" -> "minor";
            case "path", "footway", "steps", "cycleway", "bridleway" -> "path";
            case "rail", "light_rail", "narrow_gauge", "subway", "tram", "funicular", "monorail" -> "rail";
            default -> null;
        };
    }

    private static String place(String kind) {
        return switch (kind) {
            case "capital", "state_capital", "city" -> "city";
            case "town" -> "town";
            default -> "village";
        };
    }
}
