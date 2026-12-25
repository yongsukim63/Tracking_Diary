package com.example.trackingdiary;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 찍어 둔 위치를 BRouter 공개 서버에 보내 길을 따라 이은 GPX를 받는다. */
final class Router {
    enum Way {
        HIKING("등산로로 잇기", "hiking-mountain", "hiking"),
        CYCLING("자전거길로 잇기", "trekking", "cycling");

        final String label;
        private final String profile;
        private final String gpxType;

        Way(String label, String profile, String gpxType) {
            this.label = label;
            this.profile = profile;
            this.gpxType = gpxType;
        }
    }

    private static final String SERVER = "https://brouter.de/brouter";
    private static final Pattern NAME = Pattern.compile("<name>[^<]*</name>");
    private static final Pattern POINT = Pattern.compile("<trkpt lon=\"([-0-9.]+)\" lat=\"([-0-9.]+)\"");
    /** 서버는 길이 없는 곳을 찍어도 아주 먼 길로 끌어다 잇는다. 이보다 멀면 잘못된 경로로 본다. */
    private static final double MAX_OFF_ROAD_M = 500;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private Router() {}

    /** 위치를 순서대로 잇는 GPX. 서버 응답을 기다리므로 화면 스레드에서 부르지 않는다. */
    static String request(List<TrackPath.Place> places, Way way, LocalDate date) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(address(places, way))
                .timeout(Duration.ofSeconds(60)).header("User-Agent", TileSource.USER_AGENT).build();
        HttpResponse<String> response;
        try {
            response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new IOException("BRouter 서버가 제때 응답하지 않습니다. 잠시 뒤 다시 해 주세요.", e);
        } catch (ConnectException e) {
            throw new IOException("BRouter 서버에 연결하지 못했습니다. 인터넷 연결을 확인해 주세요.", e);
        }
        return withDate(finish(response.statusCode(), response.body(), places, way), date,
                TimeZones.at(places.get(0).lat(), places.get(0).lon()));
    }

    /** 일지 날짜를 적는다. 지나간 시각은 알 수 없으므로 점마다 시각을 지어 넣지 않고 파일 정보에만 둔다.
     *  GPX의 시각은 UTC라서, 날짜가 밀리지 않게 현지 정오로 적는다. */
    static String withDate(String gpx, LocalDate date, ZoneId zone) {
        return gpx.replaceFirst("<trk>", "<metadata><time>" + date.atTime(12, 0).atZone(zone).toInstant()
                + "</time></metadata>\n <trk>");
    }

    static URI address(List<TrackPath.Place> places, Way way) {
        String points = places.stream().map(p -> String.format(Locale.ROOT, "%.6f,%.6f", p.lon(), p.lat()))
                .collect(Collectors.joining("|"));
        return URI.create(SERVER + "?lonlats=" + URLEncoder.encode(points, StandardCharsets.UTF_8)
                + "&profile=" + way.profile + "&alternativeidx=0&format=gpx");
    }

    /** 응답을 확인하고, 경로 이름과 활동 종류를 일지에 맞게 적는다. */
    static String finish(int status, String body, List<TrackPath.Place> places, Way way) throws IOException {
        if (status != 200 || !body.contains("<trkpt")) {
            String reason = body.lines().findFirst().orElse("").strip();
            if (reason.contains("watchdog")) { // 계산이 오래 걸리거나 서버가 붐비면 중단한다.
                throw new IOException("BRouter 서버가 계산을 중단했습니다. 위치가 너무 멀거나 서버가 붐비는 경우입니다.\n"
                        + "사이에 위치를 더 찍거나 잠시 뒤 다시 해 주세요.");
            }
            if (reason.length() > 200 || reason.startsWith("<")) reason = "";
            throw new IOException("위치를 잇는 길을 찾지 못했습니다. (서버 응답 " + status
                    + (reason.isEmpty() ? "" : ": " + reason) + ")");
        }
        for (TrackPath.Place place : places) {
            double nearest = Double.MAX_VALUE;
            for (Matcher m = POINT.matcher(body); m.find();) {
                nearest = Math.min(nearest, meters(place, Double.parseDouble(m.group(2)), Double.parseDouble(m.group(1))));
            }
            if (nearest > MAX_OFF_ROAD_M) {
                throw new IOException("'" + place.name() + "' 가까이에 지나갈 길이 없습니다. 가장 가까운 길이 "
                        + DiaryWriter.distance(nearest) + " 떨어져 있습니다.\n길 위로 위치를 옮겨 찍어 주세요.");
            }
        }
        String name = places.get(0).name() + " ~ " + places.get(places.size() - 1).name();
        name = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return NAME.matcher(body).replaceFirst(Matcher.quoteReplacement(
                "<name>" + name + "</name>\n  <type>" + way.gpxType + "</type>"));
    }

    private static double meters(TrackPath.Place p, double lat, double lon) {
        double y = Math.toRadians(lat - p.lat());
        double x = Math.toRadians(lon - p.lon()) * Math.cos(Math.toRadians(p.lat()));
        return Math.hypot(x, y) * 6_371_009;
    }
}
