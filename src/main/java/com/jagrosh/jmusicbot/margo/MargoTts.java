/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.margo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.BotConfig;
import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.DefaultAudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.event.AudioEventAdapter;
import com.sedmelluq.discord.lavaplayer.source.local.LocalAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import com.sedmelluq.discord.lavaplayer.track.playback.AudioFrame;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 瑪格本機修改：朗讀（文字轉語音）。
 *
 * <p>管理員用 /ttschannel（中文介面「朗讀頻道」）指定文字頻道；那裡的訊息由 {@link MargoTtsListener}
 * 整理成要念的句子交給這裡。這裡負責：呼叫 Google Cloud Text-to-Speech 把句子轉成 MP3、
 * 用另一組 lavaplayer 播放器一句一句播、記錄每月用了多少字。
 *
 * <p>朗讀的聲音從音樂的 {@code AudioHandler} 送出：音樂沒有聲音時才輪到朗讀，音樂一開始播，
 * 還沒念完的朗讀全部取消（瑪格在放歌時不念）。
 *
 * <p>設定存在工作目錄的 margo-tts.json（伺服器 ID → 頻道 ID），用量存在 margo-tts-usage.json。
 */
public final class MargoTts
{
    private static final Logger LOG = LoggerFactory.getLogger(MargoTts.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path CHANNELS_FILE = Paths.get("margo-tts.json");
    private static final Path USAGE_FILE = Paths.get("margo-tts-usage.json");
    /** Google 的帳單月份以美國太平洋時間計算。 */
    private static final ZoneId BILLING_ZONE = ZoneId.of("America/Los_Angeles");
    private static final String ENDPOINT = "https://texttospeech.googleapis.com/v1/text:synthesize";
    /** 每個伺服器最多排幾句，太多就不收（避免洗頻道時念不完）。 */
    private static final int MAX_QUEUE = 15;
    /** 同一種錯誤在同一個伺服器多久才再提醒一次。 */
    private static final long ERROR_NOTICE_INTERVAL_MS = 30 * 60 * 1000L;

    private static final Map<Long, Long> CHANNELS = new ConcurrentHashMap<>();
    private static final Map<Long, GuildTts> GUILDS = new ConcurrentHashMap<>();
    private static final Map<String, Long> NOTICES = new ConcurrentHashMap<>();
    private static final ExecutorService WORKERS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "margo-tts");
        t.setDaemon(true);
        return t;
    });

    private static volatile Bot bot;
    private static volatile AudioPlayerManager players;
    private static volatile HttpClient http;
    private static String usageMonth = "";
    private static long usageCharacters;

    private MargoTts()
    {
    }

    public static void start(Bot b)
    {
        bot = b;
        loadChannels();
        loadUsage();
    }

    // ---- 設定 ----

    public static boolean isConfigured()
    {
        return bot != null && bot.getConfig().hasTtsApiKey();
    }

    public static boolean isSupported()
    {
        return bot != null && !bot.getConfig().isLavalinkMode();
    }

    public static Long channelId(Guild guild)
    {
        return CHANNELS.get(guild.getIdLong());
    }

    /** 設定或取消（channel 為 null）朗讀頻道。 */
    public static void setChannel(Guild guild, GuildMessageChannel channel)
    {
        if (channel == null)
        {
            CHANNELS.remove(guild.getIdLong());
            stop(guild.getIdLong());
        }
        else
            CHANNELS.put(guild.getIdLong(), channel.getIdLong());
        saveChannels();
    }

    // ---- 用量 ----

    public static synchronized long usedThisMonth()
    {
        rollMonth();
        return usageCharacters;
    }

    public static long monthlyLimit()
    {
        return bot == null ? 0 : bot.getConfig().getTtsMonthlyLimit();
    }

    /** 這句念下去會不會超過這個月的上限。 */
    public static synchronized boolean wouldExceed(int characters)
    {
        long limit = monthlyLimit();
        rollMonth();
        return limit > 0 && usageCharacters + characters > limit;
    }

    private static synchronized void addUsage(int characters)
    {
        rollMonth();
        usageCharacters += characters;
        saveUsage();
    }

    private static void rollMonth()
    {
        String now = YearMonth.now(BILLING_ZONE).toString();
        if (!now.equals(usageMonth))
        {
            usageMonth = now;
            usageCharacters = 0;
            NOTICES.keySet().removeIf(k -> k.startsWith("quota:"));
        }
    }

    // ---- 播放 ----

    /** 音樂沒有聲音時，由 AudioHandler 呼叫，取朗讀的下一個音訊框。 */
    public static AudioFrame provide(long guildId)
    {
        GuildTts g = GUILDS.get(guildId);
        return g == null ? null : g.player.provide();
    }

    /** 音樂有聲音時，由 AudioHandler 呼叫：正在念或排著的朗讀全部取消。 */
    public static void onMusicFrame(long guildId)
    {
        GuildTts g = GUILDS.get(guildId);
        if (g != null && g.active())
            g.clear();
    }

    public static void stop(long guildId)
    {
        GuildTts g = GUILDS.get(guildId);
        if (g != null)
            g.clear();
    }

    /**
     * 排一句要念的話。呼叫前要先確定瑪格已經在說話的人所在的語音頻道。
     *
     * @return false 表示排太多了，這句不念
     */
    public static boolean enqueue(Guild guild, GuildMessageChannel channel, String text)
    {
        GuildTts g = GUILDS.computeIfAbsent(guild.getIdLong(), id -> new GuildTts(id));
        return g.offer(new Item(text, guild, channel));
    }

    /** 同一種提醒在同一個伺服器隔一段時間才發一次。 */
    public static boolean shouldNotice(long guildId, String kind, long intervalMs)
    {
        String key = kind + ":" + guildId;
        long now = System.currentTimeMillis();
        Long last = NOTICES.get(key);
        if (last != null && (intervalMs <= 0 || now - last < intervalMs))
            return false;
        NOTICES.put(key, now);
        return true;
    }

    private static AudioPlayerManager players()
    {
        if (players == null)
        {
            synchronized (MargoTts.class)
            {
                if (players == null)
                {
                    DefaultAudioPlayerManager m = new DefaultAudioPlayerManager();
                    // 只放本機檔案來源：朗讀的音訊是 Google 回來、存在暫存檔的 MP3
                    m.registerSourceManager(new LocalAudioSourceManager());
                    players = m;
                }
            }
        }
        return players;
    }

    private static HttpClient http()
    {
        if (http == null)
        {
            synchronized (MargoTts.class)
            {
                if (http == null)
                    http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            }
        }
        return http;
    }

    /** 呼叫 Google Cloud Text-to-Speech，回傳 MP3。 */
    private static byte[] synthesize(String text) throws IOException, InterruptedException, TtsHttpException
    {
        BotConfig config = bot.getConfig();
        String voice = config.getTtsVoice();
        String[] parts = voice.split("-");
        String languageCode = parts.length >= 2 ? parts[0] + "-" + parts[1] : "cmn-TW";

        ObjectNode body = MAPPER.createObjectNode();
        body.putObject("input").put("text", text);
        body.putObject("voice").put("languageCode", languageCode).put("name", voice);
        body.putObject("audioConfig").put("audioEncoding", "MP3");

        HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-goog-api-key", config.getTtsGoogleApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = http().send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200)
        {
            String reason = "";
            try
            {
                JsonNode err = MAPPER.readTree(res.body()).path("error");
                reason = err.path("status").asText("") + " " + err.path("message").asText("");
            }
            catch (IOException ignored)
            {
            }
            throw new TtsHttpException(res.statusCode(), reason.trim());
        }
        String audio = MAPPER.readTree(res.body()).path("audioContent").asText("");
        if (audio.isEmpty())
            throw new IOException("Google 回傳的內容沒有音訊");
        return Base64.getDecoder().decode(audio);
    }

    static final class TtsHttpException extends Exception
    {
        final int status;

        TtsHttpException(int status, String reason)
        {
            super("HTTP " + status + (reason.isEmpty() ? "" : "：" + reason));
            this.status = status;
        }
    }

    private record Item(String text, Guild guild, GuildMessageChannel channel)
    {
    }

    /** 一個伺服器的朗讀播放器和待念清單，一次只念一句。 */
    private static final class GuildTts extends AudioEventAdapter
    {
        final long guildId;
        final AudioPlayer player;
        private final Deque<Item> queue = new ArrayDeque<>();
        private boolean busy;
        private Path currentFile;

        GuildTts(long guildId)
        {
            this.guildId = guildId;
            this.player = players().createPlayer();
            this.player.setVolume(bot.getConfig().getTtsVolume());
            this.player.addListener(this);
        }

        synchronized boolean active()
        {
            return busy || !queue.isEmpty();
        }

        synchronized boolean offer(Item item)
        {
            if (queue.size() >= MAX_QUEUE)
                return false;
            queue.add(item);
            if (!busy)
            {
                busy = true;
                WORKERS.execute(this::playNext);
            }
            return true;
        }

        void clear()
        {
            synchronized (this)
            {
                queue.clear();
            }
            // 停止會觸發 onTrackEnd，接著發現清單是空的就閒下來
            player.stopTrack();
        }

        private void playNext()
        {
            Item item;
            synchronized (this)
            {
                deleteCurrent();
                item = queue.poll();
                if (item == null)
                {
                    busy = false;
                    return;
                }
            }
            try
            {
                int chars = item.text().codePointCount(0, item.text().length());
                if (wouldExceed(chars))
                {
                    notifyQuota(item);
                    synchronized (this)
                    {
                        queue.clear();
                    }
                    playNext();
                    return;
                }
                byte[] mp3 = synthesize(item.text());
                addUsage(chars);
                Path file = Files.createTempFile("margo-tts-", ".mp3");
                Files.write(file, mp3);
                synchronized (this)
                {
                    currentFile = file;
                }
                players().loadItemOrdered(this, file.toAbsolutePath().toString(), new AudioLoadResultHandler()
                {
                    @Override
                    public void trackLoaded(AudioTrack track)
                    {
                        if (!player.startTrack(track, false))
                            WORKERS.execute(GuildTts.this::playNext);
                    }

                    @Override
                    public void playlistLoaded(AudioPlaylist playlist)
                    {
                        WORKERS.execute(GuildTts.this::playNext);
                    }

                    @Override
                    public void noMatches()
                    {
                        LOG.warn("朗讀的音訊檔讀不到");
                        WORKERS.execute(GuildTts.this::playNext);
                    }

                    @Override
                    public void loadFailed(FriendlyException e)
                    {
                        LOG.warn("朗讀的音訊檔載入失敗：{}", e.getMessage());
                        WORKERS.execute(GuildTts.this::playNext);
                    }
                });
            }
            catch (TtsHttpException e)
            {
                LOG.warn("Google 文字轉語音失敗：{}", e.getMessage());
                notifyError(item, e.status);
                playNext();
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                synchronized (this)
                {
                    queue.clear();
                    busy = false;
                }
            }
            catch (Exception e)
            {
                LOG.warn("朗讀失敗：{}", e.toString());
                playNext();
            }
        }

        @Override
        public void onTrackEnd(AudioPlayer p, AudioTrack track, AudioTrackEndReason endReason)
        {
            WORKERS.execute(this::playNext);
        }

        private void deleteCurrent()
        {
            if (currentFile != null)
            {
                try
                {
                    Files.deleteIfExists(currentFile);
                }
                catch (IOException ignored)
                {
                }
                currentFile = null;
            }
        }

        private void notifyQuota(Item item)
        {
            if (!shouldNotice(guildId, "quota", 0))
                return;
            LOG.warn("朗讀已達本月上限：{} / {} 字", usedThisMonth(), monthlyLimit());
            send(item, bot.msg(item.guild(), "margo.tts.quotaReached",
                    String.format("%,d", usedThisMonth()), String.format("%,d", monthlyLimit())));
        }

        private void notifyError(Item item, int status)
        {
            if (!shouldNotice(guildId, "error" + status, ERROR_NOTICE_INTERVAL_MS))
                return;
            String key = status == 400 || status == 401 || status == 403 ? "margo.tts.keyError" : "margo.tts.apiError";
            send(item, bot.msg(item.guild(), key, status));
        }

        private void send(Item item, String text)
        {
            try
            {
                item.channel().sendMessage("⚠️ " + text).setAllowedMentions(java.util.Collections.emptyList())
                        .queue(null, err -> LOG.warn("朗讀提醒傳不出去：{}", err.getMessage()));
            }
            catch (Exception e)
            {
                LOG.warn("朗讀提醒傳不出去：{}", e.toString());
            }
        }
    }

    // ---- 存檔 ----

    private static void loadChannels()
    {
        try
        {
            if (!Files.exists(CHANNELS_FILE))
                return;
            JsonNode root = MAPPER.readTree(Files.readString(CHANNELS_FILE, StandardCharsets.UTF_8));
            for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); )
            {
                Map.Entry<String, JsonNode> e = it.next();
                CHANNELS.put(Long.parseLong(e.getKey()), Long.parseLong(e.getValue().asText()));
            }
            LOG.info("載入朗讀頻道設定：{} 個伺服器", CHANNELS.size());
        }
        catch (Exception e)
        {
            LOG.warn("讀取 margo-tts.json 失敗", e);
        }
    }

    private static synchronized void saveChannels()
    {
        ObjectNode root = MAPPER.createObjectNode();
        CHANNELS.forEach((g, c) -> root.put(String.valueOf(g), String.valueOf(c)));
        writeJson(CHANNELS_FILE, root);
    }

    private static synchronized void loadUsage()
    {
        try
        {
            if (Files.exists(USAGE_FILE))
            {
                JsonNode root = MAPPER.readTree(Files.readString(USAGE_FILE, StandardCharsets.UTF_8));
                usageMonth = root.path("month").asText("");
                usageCharacters = root.path("characters").asLong(0);
            }
        }
        catch (Exception e)
        {
            LOG.warn("讀取 margo-tts-usage.json 失敗", e);
        }
        rollMonth();
        LOG.info("朗讀用量：{} 已用 {} 字", usageMonth, usageCharacters);
    }

    private static void saveUsage()
    {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("month", usageMonth);
        root.put("characters", usageCharacters);
        writeJson(USAGE_FILE, root);
    }

    private static void writeJson(Path file, ObjectNode root)
    {
        try
        {
            Path tmp = Paths.get(file.getFileName() + ".tmp");
            Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (Exception e)
        {
            LOG.warn("寫入 {} 失敗", file, e);
        }
    }
}
