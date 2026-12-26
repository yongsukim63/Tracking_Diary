package com.example.trackingdiary;

import java.util.List;

/** 가입이나 API 키 없이 쓸 수 있는 공개 지도. */
enum MapSource {
    OPENFREEMAP("OpenFreeMap", "봉우리와 고개 이름이 가장 자세함, 등산로는 확대하면 나옴",
            "https://tiles.openfreemap.org/planet", true, false, 14,
            List.of(new Credit("OpenFreeMap", "https://openfreemap.org"), Credit.OPENMAPTILES, Credit.OSM)),
    OPENSTREETMAP("OpenStreetMap 공식", "수정 내용이 빨리 반영됨, 봉우리 이름은 없음",
            "https://vector.openstreetmap.org/shortbread_v1/{z}/{x}/{y}.mvt", false, true, 14,
            List.of(Credit.OSM)),
    VERSATILES("VersaTiles", "등산로가 넓은 화면에서도 보임, 봉우리 이름 포함",
            "https://tiles.versatiles.org/tiles/osm-vector/{z}/{x}/{y}", false, true, 14,
            List.of(new Credit("VersaTiles", "https://versatiles.org"), Credit.OSM)),
    OSM_US("OpenStreetMap US", "비상업적 소량 사용만 무료",
            "https://tiles.openstreetmap.us/vector/openmaptiles/{z}/{x}/{y}.mvt", false, false, 14,
            List.of(new Credit("OpenStreetMap US", "https://tiles.openstreetmap.us"), Credit.OPENMAPTILES, Credit.OSM)),
    /** 위치를 찍는 지도에서만 쓴다. 화면에 보이는 만큼만 받아야 하고, 한꺼번에 받는 것(영상 만들기)은 금지되어 있다. https://operations.osmfoundation.org/policies/tiles/ */
    OSM_STANDARD("OpenStreetMap 표준", "BRouter 웹의 기본 지도",
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png", false, false, 19,
            List.of(Credit.OSM)),
    OPENTOPOMAP("OpenTopoMap", "등고선과 음영이 그려진 등산용 지형도",
            "https://a.tile.opentopomap.org/{z}/{x}/{y}.png", false, false, 17,
            List.of(Credit.OSM, new Credit("SRTM", "https://www.earthdata.nasa.gov/data/instruments/srtm"),
                    new Credit("지도 표현: © OpenTopoMap", "https://opentopomap.org"),
                    new Credit("CC-BY-SA", "https://creativecommons.org/licenses/by-sa/3.0/"))),
    /** 뒤에 나온 판은 비상업용이라, 어디에나 올릴 수 있는 2016년 판(CC BY 4.0)을 쓴다. 지명은 OpenFreeMap에서 가져와 얹는다. */
    SATELLITE("위성사진", "Sentinel-2 위성사진, 크게 확대하면 흐려짐",
            "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless_3857/default/g/{z}/{y}/{x}.jpg", false, false, 14,
            List.of(new Credit("Sentinel-2 cloudless – s2maps.eu by EOX IT Services GmbH (Contains modified Copernicus Sentinel data 2016 & 2017)",
                    "https://s2maps.eu"), new Credit("OpenFreeMap", "https://openfreemap.org"), Credit.OPENMAPTILES, Credit.OSM)),
    /** 이용 조건이 타일을 모아 두는 것을 막으므로 화면에 보이는 만큼만 받고, 디스크에 보관하거나 영상에 쓰지 않는다.
     *  사진이 없는 곳에서 안내 그림 대신 404를 받으려고 blankTile을 끈다. https://www.esri.com/content/dam/arcgisonline/docs/tou_summary.pdf */
    ESRI("위성사진 (Esri)", "확대해도 선명함, 선명한 정도는 지역마다 다름",
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?blankTile=false", false, false, 19,
            List.of(new Credit("Powered by Esri", "https://www.esri.com"),
                    new Credit("Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community", "https://www.arcgis.com/home/item.html?id=10df2279f9684e4a9f6a7f08febac2a9"),
                    new Credit("OpenFreeMap", "https://openfreemap.org"), Credit.OPENMAPTILES, Credit.OSM)),
    /** 내려받지 않고 {@link OfflineMap}이 그린다. */
    MAPSFORGE("Mapsforge", "", "", false, false, 0,
            List.of(new Credit("Mapsforge", "https://github.com/mapsforge/mapsforge"), Credit.OSM)),

    CONTOURS("등고선", "",
            "https://tiles.versatiles.org/tiles/contour-vector/{z}/{x}/{y}", false, false, 13,
            List.of(new Credit("등고선: VersaTiles", "https://versatiles.org/sources/"))),
    HILLSHADE("음영기복", "",
            "https://tiles.versatiles.org/tiles/hillshade-vector/{z}/{x}/{y}", false, false, 12,
            List.of(new Credit("음영: Mapzen Terrain Tiles",
                    "https://github.com/tilezen/joerd/blob/master/docs/attribution.md"))),
    /** 색에 고도를 적은 그림. 3D 영상의 땅을 세우는 데 쓴다. */
    ELEVATION("고도", "",
            "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png", false, false, 15,
            List.of(new Credit("고도: Mapzen Terrain Tiles",
                    "https://github.com/tilezen/joerd/blob/master/docs/attribution.md")));

    /** 지도에 반드시 표시해야 하는 출처. */
    record Credit(String text, String url) {
        static final Credit OSM = new Credit("© OpenStreetMap", "https://www.openstreetmap.org/copyright");
        static final Credit OPENMAPTILES = new Credit("© OpenMapTiles", "https://www.openmaptiles.org/");
    }

    /** 인터넷에서 받아 바탕에 까는 지도. */
    static final List<MapSource> BASES = List.of(OPENFREEMAP, OPENSTREETMAP, VERSATILES, OSM_US, OPENTOPOMAP, SATELLITE, ESRI);

    final String label;
    final String description;
    /** 타일 주소. {@link #indexed}이면 타일 주소가 적힌 TileJSON의 주소. */
    final String url;
    final boolean indexed;
    /** Shortbread 스키마 여부. 아니면 OpenMapTiles 스키마. */
    final boolean shortbread;
    /** 타일이 제공되는 가장 큰 배율. 더 확대하면 이 배율의 타일을 키워 그린다. */
    final int maxZoom;
    final List<Credit> credits;

    /** 글자와 등고선까지 다 그려진 그림인지. */
    boolean raster() {
        return this == OSM_STANDARD || this == OPENTOPOMAP || photo() || this == MAPSFORGE || this == ELEVATION;
    }

    /** 글자가 없는 위성사진인지. 지명을 OpenFreeMap에서 가져와 얹는다. */
    boolean photo() {
        return this == SATELLITE || this == ESRI;
    }

    /** 받은 타일을 디스크에 보관하고, 영상에 쓸 만큼 한꺼번에 받아도 되는지. */
    boolean storable() {
        return this != ESRI;
    }

    MapSource(String label, String description, String url, boolean indexed, boolean shortbread, int maxZoom,
              List<Credit> credits) {
        this.label = label;
        this.description = description;
        this.url = url;
        this.indexed = indexed;
        this.shortbread = shortbread;
        this.maxZoom = maxZoom;
        this.credits = credits;
    }
}
