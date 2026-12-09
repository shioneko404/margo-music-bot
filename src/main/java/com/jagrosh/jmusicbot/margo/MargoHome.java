/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.margo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.audio.AudioHandler;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.audio.AudioSendHandler;
import net.dv8tion.jda.api.audio.hooks.ConnectionStatus;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.GuildVoiceState;
import net.dv8tion.jda.api.entities.channel.middleman.AudioChannel;
import net.dv8tion.jda.api.exceptions.PermissionException;
import net.dv8tion.jda.api.managers.AudioManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 瑪格本機修改：掛機頻道。
 *
 * <p>每個伺服器可以用 /home（中文介面叫「掛機頻道」）指定一個語音頻道。瑪格不在任何語音頻道時
 * （剛開機、被斷線、被人中斷連線），每 15 秒檢查一次，自己回到這個頻道待著。
 * 設定存在工作目錄的 margo-home.json（伺服器 ID → 頻道 ID）。
 *
 * <p>另外提供 {@link #shouldFollow}：瑪格閒著（沒在播歌，或她的頻道裡沒有人在聽）時，
 * 別的語音頻道的人點歌，她會換到那個人的頻道。
 */
public final class MargoHome
{
    private static final Logger LOG = LoggerFactory.getLogger(MargoHome.class);
    private static final Path FILE = Paths.get("margo-home.json");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<Long, Long> HOMES = new ConcurrentHashMap<>();
    private static final Set<Long> WARNED = ConcurrentHashMap.newKeySet();
    private static volatile Bot bot;

    private MargoHome() {}

    public static void start(Bot b)
    {
        bot = b;
        load();
        b.getThreadpool().scheduleWithFixedDelay(MargoHome::tick, 20, 15, TimeUnit.SECONDS);
    }

    public static AudioChannel get(Guild guild)
    {
        Long id = HOMES.get(guild.getIdLong());
        return id == null ? null : guild.getChannelById(AudioChannel.class, id);
    }

    /** 設定或取消（channel 為 null）掛機頻道。設定後如果瑪格不在語音頻道，馬上過去。 */
    public static void set(Guild guild, AudioChannel channel)
    {
        if (channel == null)
            HOMES.remove(guild.getIdLong());
        else
            HOMES.put(guild.getIdLong(), channel.getIdLong());
        WARNED.remove(guild.getIdLong());
        save();
        if (channel != null && bot != null)
            bot.getThreadpool().submit(() -> goHome(guild));
    }

    /**
     * 點歌的人在別的語音頻道時，瑪格要不要跟過去：
     * 她已經在某個頻道、而且閒著（沒在播歌，或她的頻道裡沒有人在聽）才跟。
     * 有設定「只能在某個頻道播放」（/setvc）時，只會跟到那個頻道。
     */
    public static boolean shouldFollow(Guild guild, GuildVoiceState userState, AudioChannel restricted, JDA jda)
    {
        if (bot == null || bot.getConfig().isLavalinkMode() || userState == null)
            return false;
        AudioChannel self = guild.getSelfMember().getVoiceState() == null ? null
                : guild.getSelfMember().getVoiceState().getChannel();
        AudioChannel target = userState.getChannel();
        if (self == null || target == null || userState.isDeafened() || target.equals(self))
            return false;
        if (restricted != null && !restricted.equals(target))
            return false;
        if (guild.getAfkChannel() != null && guild.getAfkChannel().equals(target))
            return false;
        AudioSendHandler h = guild.getAudioManager().getSendingHandler();
        boolean playing = h instanceof AudioHandler && ((AudioHandler) h).isMusicPlaying(jda);
        boolean listeners = self.getMembers().stream().anyMatch(m -> !m.getUser().isBot()
                && m.getVoiceState() != null && !m.getVoiceState().isDeafened());
        return !playing || !listeners;
    }

    private static void tick()
    {
        try
        {
            JDA jda = bot.getJDA();
            if (jda == null || jda.getStatus() != JDA.Status.CONNECTED)
                return;
            for (Long id : HOMES.keySet())
            {
                Guild guild = jda.getGuildById(id);
                if (guild != null)
                    goHome(guild);
            }
        }
        catch (Throwable t)
        {
            LOG.warn("掛機頻道檢查失敗", t);
        }
    }

    private static void goHome(Guild guild)
    {
        try
        {
            if (bot.getConfig().isLavalinkMode())
                return;
            Long id = HOMES.get(guild.getIdLong());
            if (id == null)
                return;
            GuildVoiceState vs = guild.getSelfMember().getVoiceState();
            if (vs != null && vs.inAudioChannel())
                return;
            AudioManager am = guild.getAudioManager();
            ConnectionStatus st = am.getConnectionStatus();
            if (st == ConnectionStatus.CONNECTED || st == ConnectionStatus.AUDIO_REGION_CHANGE
                    || st == ConnectionStatus.SHUTTING_DOWN || st.name().startsWith("CONNECTING"))
                return;
            AudioChannel channel = guild.getChannelById(AudioChannel.class, id);
            if (channel == null)
            {
                warnOnce(guild, "找不到掛機頻道（可能被刪掉了）：guild={}, channel={}", guild.getId(), id);
                return;
            }
            bot.getPlayerManager().setUpHandler(guild);
            am.openAudioConnection(channel);
            WARNED.remove(guild.getIdLong());
            LOG.info("回到掛機頻道：guild={}, channel={}", guild.getId(), channel.getName());
        }
        catch (PermissionException e)
        {
            warnOnce(guild, "沒有權限進入掛機頻道：guild={}, {}", guild.getId(), e.getMessage());
        }
        catch (Throwable t)
        {
            warnOnce(guild, "回到掛機頻道失敗：guild={}, {}", guild.getId(), t.toString());
        }
    }

    private static void warnOnce(Guild guild, String format, Object... args)
    {
        if (WARNED.add(guild.getIdLong()))
            LOG.warn(format, args);
    }

    private static void load()
    {
        try
        {
            if (!Files.exists(FILE))
                return;
            JsonNode root = MAPPER.readTree(Files.readString(FILE, StandardCharsets.UTF_8));
            for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); )
            {
                Map.Entry<String, JsonNode> e = it.next();
                HOMES.put(Long.parseLong(e.getKey()), Long.parseLong(e.getValue().asText()));
            }
            LOG.info("載入掛機頻道設定：{} 個伺服器", HOMES.size());
        }
        catch (Exception e)
        {
            LOG.warn("讀取 margo-home.json 失敗", e);
        }
    }

    private static synchronized void save()
    {
        try
        {
            ObjectNode root = MAPPER.createObjectNode();
            HOMES.forEach((g, c) -> root.put(String.valueOf(g), String.valueOf(c)));
            Path tmp = Paths.get("margo-home.json.tmp");
            Files.writeString(tmp, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
            Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        catch (Exception e)
        {
            LOG.warn("寫入 margo-home.json 失敗", e);
        }
    }
}
