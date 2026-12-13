/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.margo;

import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.audio.AudioHandler;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.GuildVoiceState;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageType;
import net.dv8tion.jda.api.entities.channel.concrete.VoiceChannel;
import net.dv8tion.jda.api.entities.channel.middleman.AudioChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.emoji.CustomEmoji;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.exceptions.PermissionException;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 瑪格本機修改：朗讀頻道的訊息 → 要念的句子。
 *
 * <p>只念朗讀頻道裡、真人、而且人在語音頻道的訊息。瑪格在放歌（有歌在播或清單不是空的）時不念；
 * 她閒著但在別的語音頻道時，照「閒著會跟過去」的規則（{@link MargoHome#shouldFollow}）換過去。
 *
 * <p>整理方式：網址念「連結」、附件念「附件」、貼圖念「貼圖」、防雷文字念「劇透」、程式碼區塊念「程式碼」，
 * 自訂表情只念名字，同一個字連續太多次只留五個，超過 tts.maxLength 的部分截掉。換人說話（或隔了兩分鐘）
 * 時，前面加「某某說」。
 */
public class MargoTtsListener extends ListenerAdapter
{
    private static final Logger LOG = LoggerFactory.getLogger(MargoTtsListener.class);
    private static final Pattern CODE_BLOCK = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern SPOILER = Pattern.compile("\\|\\|[\\s\\S]+?\\|\\|");
    private static final Pattern URL = Pattern.compile("(?i)\\bhttps?://\\S+|\\bwww\\.\\S+");
    private static final Pattern LINE_MARKUP = Pattern.compile("(?m)^\\s*(?:>{1,3}|#{1,3}|-#)\\s+");
    private static final Pattern INLINE_MARKUP = Pattern.compile("\\*\\*|__|~~|[*`]");
    private static final Pattern MENTION_SIGN = Pattern.compile("(^|\\s)[@#](?=\\S)");
    private static final Pattern REPEAT = Pattern.compile("(.)\\1{5,}");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    /** 同一個人隔多久沒講話，再講時要重新說名字。 */
    private static final long SPEAKER_RESET_MS = 2 * 60 * 1000L;

    private final Bot bot;
    private final Map<Long, long[]> lastSpeaker = new ConcurrentHashMap<>();

    public MargoTtsListener(Bot bot)
    {
        this.bot = bot;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event)
    {
        try
        {
            handle(event);
        }
        catch (Exception e)
        {
            LOG.warn("處理朗讀訊息失敗：{}", e.toString());
        }
    }

    private void handle(MessageReceivedEvent event)
    {
        if (!event.isFromGuild() || event.getAuthor().isBot() || event.isWebhookMessage()
                || !MargoTts.isConfigured() || !MargoTts.isSupported())
            return;
        Message message = event.getMessage();
        if (message.getType() != MessageType.DEFAULT && message.getType() != MessageType.INLINE_REPLY)
            return;
        Guild guild = event.getGuild();
        Long channelId = MargoTts.channelId(guild);
        if (channelId == null || channelId != event.getChannel().getIdLong()
                || !(event.getChannel() instanceof GuildMessageChannel))
            return;
        if (isPrefixCommand(guild, message.getContentRaw()))
            return;

        Member member = event.getMember();
        GuildVoiceState userState = member == null ? null : member.getVoiceState();
        AudioChannel target = userState == null ? null : userState.getChannel();
        if (target == null)
            return;
        if (guild.getAfkChannel() != null && guild.getAfkChannel().equals(target))
            return;

        // 瑪格在放歌（有歌在播或清單不是空的）時不念
        AudioHandler handler = bot.getPlayerManager().setUpHandler(guild);
        if (handler.getPlayer().getPlayingTrack() != null || !handler.getQueue().isEmpty())
            return;

        VoiceChannel restricted = bot.getSettingsManager().getSettings(guild).getVoiceChannel(guild);
        if (restricted != null && !restricted.equals(target))
            return;

        String text = clean(guild, message);
        if (text == null)
            return;

        GuildVoiceState selfState = guild.getSelfMember().getVoiceState();
        AudioChannel self = selfState == null ? null : selfState.getChannel();
        try
        {
            if (self == null)
                guild.getAudioManager().openAudioConnection(target);
            else if (!self.equals(target))
            {
                if (!MargoHome.shouldFollow(guild, userState, restricted, event.getJDA()))
                    return;
                MargoTts.stop(guild.getIdLong());
                guild.getAudioManager().openAudioConnection(target);
            }
        }
        catch (PermissionException e)
        {
            LOG.info("朗讀：沒有權限進入語音頻道 {}：{}", target.getName(), e.getMessage());
            return;
        }

        String said = withSpeaker(guild, member, text);
        if (!MargoTts.enqueue(guild, (GuildMessageChannel) event.getChannel(), said))
            LOG.debug("朗讀：排太多了，略過一則訊息");
    }

    private boolean isPrefixCommand(Guild guild, String raw)
    {
        String guildPrefix = bot.getSettingsManager().getSettings(guild).getPrefix();
        for (String p : new String[] { bot.getConfig().getPrefix(), bot.getConfig().getAltPrefix(), guildPrefix })
        {
            if (p != null && !p.isBlank() && !"@mention".equalsIgnoreCase(p) && raw.startsWith(p))
                return true;
        }
        return false;
    }

    private String withSpeaker(Guild guild, Member member, String text)
    {
        long now = System.currentTimeMillis();
        long[] last = lastSpeaker.get(guild.getIdLong());
        lastSpeaker.put(guild.getIdLong(), new long[] { member.getIdLong(), now });
        if (last != null && last[0] == member.getIdLong() && now - last[1] < SPEAKER_RESET_MS)
            return text;
        return bot.msg(guild, "margo.tts.said", member.getEffectiveName(), text);
    }

    /** 把訊息整理成要念的句子；沒有東西可念時回傳 null。 */
    String clean(Guild guild, Message message)
    {
        String s = message.getContentDisplay();
        for (CustomEmoji emoji : message.getMentions().getCustomEmojis())
            s = s.replace(":" + emoji.getName() + ":", " " + emoji.getName().replace('_', ' ') + " ");
        s = CODE_BLOCK.matcher(s).replaceAll(" " + word(guild, "code") + " ");
        s = SPOILER.matcher(s).replaceAll(" " + word(guild, "spoiler") + " ");
        s = URL.matcher(s).replaceAll(" " + word(guild, "link") + " ");
        s = LINE_MARKUP.matcher(s).replaceAll("");
        s = INLINE_MARKUP.matcher(s).replaceAll("");
        s = MENTION_SIGN.matcher(s).replaceAll("$1");
        s = REPEAT.matcher(s).replaceAll("$1$1$1$1$1");
        s = SPACES.matcher(s).replaceAll(" ").trim();

        StringBuilder extra = new StringBuilder();
        if (!message.getAttachments().isEmpty())
            extra.append(' ').append(word(guild, "attachment"));
        if (!message.getStickers().isEmpty())
            extra.append(' ').append(word(guild, "sticker"));
        s = (s + extra).trim();
        if (s.isEmpty())
            return null;

        int max = bot.getConfig().getTtsMaxLength();
        if (s.codePointCount(0, s.length()) > max)
            s = s.substring(0, s.offsetByCodePoints(0, max));
        return s;
    }

    private String word(Guild guild, String key)
    {
        return bot.msg(guild, "margo.tts.words." + key);
    }
}
