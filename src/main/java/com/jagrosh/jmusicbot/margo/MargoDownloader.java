/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.margo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jagrosh.jmusicbot.BotConfig;
import com.jagrosh.jmusicbot.spotify.SpotifyReference;
import com.jagrosh.jmusicbot.spotify.SpotifyResolution;
import com.jagrosh.jmusicbot.spotify.SpotifyTokenCache;
import com.jagrosh.jmusicbot.spotify.SpotifyUrlParser;
import com.jagrosh.jmusicbot.spotify.SpotifyWebApiClient;
import net.dv8tion.jda.api.entities.Guild;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 瑪格本機修改：把一首歌下載成 MP3（/download）。
 *
 * <p>用外部的 yt-dlp 抓音訊、ffmpeg 轉成 192kbps MP3。支援 YouTube 網址、Bilibili 網址（含 BV 號）、
 * Spotify 單曲（用 Spotify API 查出「歌手 - 歌名」再到 YouTube 搜尋），以及直接打關鍵字搜尋 YouTube。
 *
 * <p>YouTube 跟點歌一樣走 config.txt 的 proxy（proxy.lavaplayer = true 時），代理帳密放在子程序的
 * 環境變數，不會出現在指令列。Bilibili 一律直連。
 *
 * <p>先只抓資訊（--write-info-json），長度換算超過伺服器附件上限就直接拒絕；沒超過才用
 * --load-info-json 下載，不用再抓一次網頁。
 *
 * <p>JVM 參數：{@code -Dmargo.ytdlp}（yt-dlp 路徑，預設找 PATH）、{@code -Dmargo.ffmpeg}（ffmpeg 路徑或資料夾，
 * 預設找 PATH）、{@code -Dmargo.downloadCooldown}（每人冷卻秒數，預設 60）、{@code -Dmargo.downloadSlots}
 * （同時下載數，預設 2）。
 */
public final class MargoDownloader
{
    private static final Logger LOG = LoggerFactory.getLogger(MargoDownloader.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final int BITRATE_KBPS = 192;
    public static final int SLOTS = Integer.getInteger("margo.downloadSlots", 2);
    public static final long COOLDOWN_SECONDS = Long.getLong("margo.downloadCooldown", 60L);
    private static final long STEP_TIMEOUT_SECONDS = 180;
    /** MP3 標頭、ID3 標籤和位元率誤差的保留空間。 */
    private static final long SIZE_MARGIN_BYTES = 256 * 1024;

    private static final Pattern URL = Pattern.compile("(?i)^https?://\\S+$");
    private static final Pattern YOUTUBE = Pattern.compile(
            "(?i)^https?://(?:(?:www|m|music)\\.)?(?:youtube\\.com|youtu\\.be)/\\S*$");
    private static final Pattern BILIBILI = Pattern.compile(
            "(?i)^https?://(?:(?:www|m)\\.)?(?:bilibili\\.com|b23\\.tv)/\\S*$");
    private static final Pattern BV = Pattern.compile("^BV[0-9A-Za-z]{10}$");
    private static final Pattern UNSAFE_FILENAME = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]+");

    private static final Semaphore slots = new Semaphore(SLOTS);
    private static final Map<Long, Long> lastUse = new ConcurrentHashMap<>();
    private static volatile SpotifyWebApiClient spotify;

    private MargoDownloader()
    {
    }

    /** 來源種類，對應語言檔 margo.download.source.* */
    public enum Source
    {
        YOUTUBE("youtube", true),
        SEARCH("search", true),
        SPOTIFY("spotify", true),
        BILIBILI("bilibili", false);

        public final String key;
        final boolean viaProxy;

        Source(String key, boolean viaProxy)
        {
            this.key = key;
            this.viaProxy = viaProxy;
        }
    }

    /** 要交給 Discord 的成品；送完要呼叫 {@link #cleanup()}。 */
    public record Result(Path file, String fileName, String title, String uploader, long durationSeconds,
                         Source source, Path workDir)
    {
        public void cleanup()
        {
            deleteQuietly(workDir);
        }
    }

    /** 給使用者看的失敗原因；key 是語言檔 margo.download.* 底下的鍵。 */
    public static final class DownloadException extends Exception
    {
        public final String key;
        public final transient Object[] args;

        DownloadException(String key, Object... args)
        {
            super(key);
            this.key = key;
            this.args = args;
        }
    }

    private record Target(String input, Source source)
    {
    }

    // ---- 冷卻與同時下載數 ----

    /** 這個人還要等幾秒才能再下載；0 是可以。 */
    public static long cooldownLeft(long userId)
    {
        Long last = lastUse.get(userId);
        if (last == null)
            return 0;
        long left = COOLDOWN_SECONDS - (System.currentTimeMillis() - last) / 1000;
        return Math.max(0, left);
    }

    public static void markUsed(long userId)
    {
        lastUse.put(userId, System.currentTimeMillis());
    }

    public static void clearCooldown(long userId)
    {
        lastUse.remove(userId);
    }

    public static boolean tryAcquireSlot()
    {
        return slots.tryAcquire();
    }

    public static void releaseSlot()
    {
        slots.release();
    }

    /**
     * 這個伺服器的機器人附件上限：沒加成和 1 級 10 MiB、2 級 50 MiB、3 級 100 MiB。
     */
    public static long uploadLimitBytes(Guild guild)
    {
        int tier = guild == null ? 0 : guild.getBoostTier().getKey();
        return switch (tier)
        {
            case 2 -> 50L * 1024 * 1024;
            case 3 -> 100L * 1024 * 1024;
            default -> 10L * 1024 * 1024;
        };
    }

    /** 在這個上限內，192kbps 的 MP3 最長能放幾秒。 */
    public static long maxSecondsFor(long limitBytes)
    {
        return Math.max(0, (limitBytes - SIZE_MARGIN_BYTES) * 8 / (BITRATE_KBPS * 1000L));
    }

    // ---- 下載 ----

    /**
     * 下載並轉成 MP3。會阻塞到完成（最多兩個步驟各 3 分鐘），請在背景執行緒呼叫。
     */
    public static Result download(BotConfig config, String query, long limitBytes) throws DownloadException
    {
        Target target = resolve(config, query);
        Path dir;
        try
        {
            dir = Files.createTempDirectory("margo-dl-");
        }
        catch (IOException e)
        {
            LOG.warn("無法建立暫存資料夾", e);
            throw new DownloadException("failed");
        }
        boolean ok = false;
        try
        {
            Result result = fetch(config, target, limitBytes, dir);
            ok = true;
            return result;
        }
        finally
        {
            if (!ok)
                deleteQuietly(dir);
        }
    }

    private static Result fetch(BotConfig config, Target target, long limitBytes, Path dir) throws DownloadException
    {
        // 第一步：只抓資訊
        Path info = dir.resolve("media.info.json");
        List<String> infoCmd = baseCommand();
        infoCmd.addAll(List.of("--no-playlist", "--skip-download", "--write-info-json",
                "--no-write-playlist-metafiles", "-o", dir.resolve("media.%(ext)s").toString(), target.input()));
        String out = run(config, infoCmd, target.source(), dir);
        if (!Files.isRegularFile(info))
            throw classify(out, true);

        JsonNode json;
        try
        {
            json = MAPPER.readTree(info.toFile());
        }
        catch (IOException e)
        {
            LOG.warn("讀不到 yt-dlp 的資訊檔", e);
            throw new DownloadException("failed");
        }

        String live = json.path("live_status").asText("");
        double duration = json.path("duration").asDouble(0);
        if (json.path("is_live").asBoolean(false) || "is_live".equals(live) || "is_upcoming".equals(live)
                || duration <= 0)
            throw new DownloadException("live");

        long seconds = Math.round(duration);
        long maxSeconds = maxSecondsFor(limitBytes);
        if (seconds > maxSeconds)
            throw new DownloadException("tooLong", formatDuration(seconds), limitBytes / (1024 * 1024),
                    formatDuration(maxSeconds));

        String title = firstText(json, "track", "title");
        if (title.isBlank())
            title = "audio";
        String uploader = firstText(json, "artist", "uploader", "channel");

        // 第二步：照剛才的資訊下載並轉檔（不用再抓一次網頁）
        List<String> dlCmd = baseCommand();
        dlCmd.addAll(List.of("--load-info-json", info.toString(),
                "-f", "bestaudio/best", "-x", "--audio-format", "mp3", "--audio-quality", BITRATE_KBPS + "K",
                "--embed-metadata",
                // Bilibili 的 CDN 會拒絕不限範圍的整檔請求，分段下載才不會 403
                "--http-chunk-size", "5M",
                "-o", dir.resolve("audio.%(ext)s").toString()));
        String ffmpeg = System.getProperty("margo.ffmpeg", "").trim();
        if (!ffmpeg.isEmpty())
            dlCmd.addAll(List.of("--ffmpeg-location", ffmpeg));
        out = run(config, dlCmd, target.source(), dir);

        Path mp3 = dir.resolve("audio.mp3");
        if (!Files.isRegularFile(mp3))
            throw classify(out, false);
        long size;
        try
        {
            size = Files.size(mp3);
        }
        catch (IOException e)
        {
            throw new DownloadException("failed");
        }
        if (size > limitBytes)
            throw new DownloadException("tooBig", String.format("%.1f", size / 1048576.0), limitBytes / (1024 * 1024));

        return new Result(mp3, safeFileName(title) + ".mp3", title, uploader, seconds, target.source(), dir);
    }

    /** 判斷來源，回傳要交給 yt-dlp 的網址或搜尋字串。 */
    private static Target resolve(BotConfig config, String query) throws DownloadException
    {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty())
            throw new DownloadException("unsupported");

        Optional<SpotifyReference> spotifyRef = SpotifyUrlParser.parse(q);
        if (spotifyRef.isPresent())
            return new Target("ytsearch1:" + spotifyQuery(config, spotifyRef.get()), Source.SPOTIFY);

        if (BV.matcher(q).matches())
            return new Target("https://www.bilibili.com/video/" + q, Source.BILIBILI);
        if (BILIBILI.matcher(q).matches())
            return new Target(q, Source.BILIBILI);
        if (YOUTUBE.matcher(q).matches())
            return new Target(q, Source.YOUTUBE);
        if (URL.matcher(q).matches() || q.regionMatches(true, 0, "spotify:", 0, 8))
            throw new DownloadException("unsupported");

        // 關鍵字：拿 YouTube 搜尋的第一個結果
        return new Target("ytsearch1:" + q, Source.SEARCH);
    }

    private static String spotifyQuery(BotConfig config, SpotifyReference ref) throws DownloadException
    {
        if (ref.type() != SpotifyReference.EntityType.TRACK)
            throw new DownloadException("spotifyOnlyTracks");
        if (!config.hasSpotifyCredentials())
            throw new DownloadException("spotifyNotConfigured");
        SpotifyWebApiClient client = spotify;
        if (client == null)
        {
            synchronized (MargoDownloader.class)
            {
                if (spotify == null)
                    spotify = new SpotifyWebApiClient(
                            new SpotifyTokenCache(config.getSpotifyClientId(), config.getSpotifyClientSecret()));
                client = spotify;
            }
        }
        try
        {
            SpotifyResolution resolution = client.resolve(ref);
            if (resolution.searchQueries().isEmpty())
                throw new DownloadException("notFound");
            return resolution.searchQueries().get(0);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new DownloadException("failed");
        }
        catch (IOException e)
        {
            LOG.warn("Spotify 查詢失敗：{}", e.getMessage());
            throw new DownloadException("notFound");
        }
    }

    private static List<String> baseCommand()
    {
        List<String> cmd = new ArrayList<>();
        cmd.add(System.getProperty("margo.ytdlp", "yt-dlp"));
        // YouTube 要用 JavaScript 執行環境解簽章；yt-dlp 預設只找 deno，這裡多開 node
        cmd.addAll(List.of("--js-runtimes", "node", "--no-progress", "--no-color", "--ignore-config"));
        return cmd;
    }

    /** 執行 yt-dlp，回傳輸出（stdout＋stderr 的最後一段）。 */
    private static String run(BotConfig config, List<String> cmd, Source source, Path dir) throws DownloadException
    {
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        for (String k : List.of("http_proxy", "https_proxy", "all_proxy", "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY"))
            env.remove(k);
        if (source.viaProxy && config.hasProxy() && config.proxyLavaplayer())
        {
            String proxy = proxyUrl(config);
            for (String k : List.of("http_proxy", "https_proxy", "all_proxy", "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY"))
                env.put(k, proxy);
        }

        Process process;
        try
        {
            process = pb.start();
        }
        catch (IOException e)
        {
            LOG.warn("無法執行 yt-dlp：{}", e.getMessage());
            throw new DownloadException("notInstalled");
        }

        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream())
            {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1)
                {
                    synchronized (output)
                    {
                        output.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                        if (output.length() > 16000)
                            output.delete(0, output.length() - 8000);
                    }
                }
            }
            catch (IOException ignored)
            {
            }
        }, "margo-ytdlp-output");
        reader.setDaemon(true);
        reader.start();

        try
        {
            if (!process.waitFor(STEP_TIMEOUT_SECONDS, TimeUnit.SECONDS))
            {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new DownloadException("timeout");
            }
            reader.join(2000);
        }
        catch (InterruptedException e)
        {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new DownloadException("failed");
        }
        synchronized (output)
        {
            return output.toString();
        }
    }

    private static String proxyUrl(BotConfig config)
    {
        String auth = "";
        String user = config.getProxyUsername();
        if (user != null && !user.isEmpty())
        {
            String pass = config.getProxyPassword() == null ? "" : config.getProxyPassword();
            auth = enc(user) + ":" + enc(pass) + "@";
        }
        return "http://" + auth + config.getProxyHost() + ":" + config.getProxyPort();
    }

    private static String enc(String s)
    {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** 依 yt-dlp 的錯誤訊息挑一個給使用者看的原因，完整輸出寫進 log。 */
    private static DownloadException classify(String out, boolean infoStep)
    {
        String o = out == null ? "" : out;
        String tail = o.length() > 1500 ? o.substring(o.length() - 1500) : o;
        LOG.warn("yt-dlp {}失敗：{}", infoStep ? "抓資訊" : "下載", tail.replace('\n', ' ').trim());
        String l = o.toLowerCase();
        if (l.contains("unable to connect to proxy") || l.contains("proxyerror"))
            return new DownloadException("proxyError");
        if (l.contains("ffmpeg not found") || l.contains("ffprobe and ffmpeg not found")
                || l.contains("ffmpeg is not installed"))
            return new DownloadException("ffmpegMissing");
        if (l.contains("confirm you") && l.contains("not a bot"))
            return new DownloadException("blocked");
        if (l.contains("live stream") || l.contains("live event") || l.contains("premieres in")
                || l.contains("premiere will begin"))
            return new DownloadException("live");
        if (l.contains("video unavailable") || l.contains("video is unavailable") || l.contains("private video") || l.contains("geo-restricted")
                || l.contains("not available in your country") || l.contains("has been removed")
                || l.contains("members-only") || l.contains("sign in to confirm your age")
                || l.contains("may be deleted"))
            return new DownloadException("unavailable");
        if (l.contains("unsupported url"))
            return new DownloadException("unsupported");
        if (infoStep && !l.contains("error"))
            // 搜尋沒有結果時 yt-dlp 不報錯，只是不寫資訊檔
            return new DownloadException("notFound");
        return new DownloadException("failed");
    }

    private static String firstText(JsonNode json, String... fields)
    {
        for (String f : fields)
        {
            String v = json.path(f).asText("").trim();
            if (!v.isEmpty())
                return v;
        }
        return "";
    }

    public static String formatDuration(long seconds)
    {
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%d:%02d", m, s);
    }

    private static String safeFileName(String title)
    {
        String name = UNSAFE_FILENAME.matcher(title).replaceAll(" ").replaceAll("\\s+", " ").trim();
        if (name.startsWith("."))
            name = name.substring(1).trim();
        if (name.codePointCount(0, name.length()) > 80)
            name = name.substring(0, name.offsetByCodePoints(0, 80)).trim();
        return name.isEmpty() ? "audio" : name;
    }

    private static void deleteQuietly(Path dir)
    {
        if (dir == null)
            return;
        try (Stream<Path> walk = Files.walk(dir))
        {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try
                {
                    Files.deleteIfExists(p);
                }
                catch (IOException ignored)
                {
                }
            });
        }
        catch (IOException ignored)
        {
        }
    }
}
