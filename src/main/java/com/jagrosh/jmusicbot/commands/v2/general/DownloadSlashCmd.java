/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.commands.v2.general;

import com.jagrosh.jdautilities.command.SlashCommandEvent;
import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.commands.v2.LocalizedSlashCommand;
import com.jagrosh.jmusicbot.margo.MargoDownloader;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 瑪格本機修改：/download（中文介面 /下載），把一首歌下載成 MP3 傳到頻道。
 * 下載和轉檔在 {@link MargoDownloader}；這裡只管冷卻、同時下載數和回覆。
 */
public class DownloadSlashCmd extends LocalizedSlashCommand
{
    private static final Logger LOG = LoggerFactory.getLogger(DownloadSlashCmd.class);
    private static final ExecutorService WORKERS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "margo-download");
        t.setDaemon(true);
        return t;
    });

    public DownloadSlashCmd(Bot bot)
    {
        super(bot);
        this.name = "download";
        this.help = "downloads a song as an MP3 file (YouTube, Bilibili, or a Spotify track)";
        this.guildOnly = true;
        this.options = Collections.singletonList(
                new OptionData(OptionType.STRING, "query",
                        "a YouTube / Bilibili / Spotify track link, or keywords to search YouTube", true));
        this.aliases = bot.getConfig().getAliases(this.name);
    }

    @Override
    protected void execute(SlashCommandEvent event)
    {
        Guild guild = event.getGuild();
        User user = event.getUser();
        String query = event.optString("query", "").trim();

        long left = MargoDownloader.cooldownLeft(user.getIdLong());
        if (left > 0)
        {
            event.reply(event.getClient().getWarning() + " " + msg(guild, user, "cooldown", left))
                    .setEphemeral(true).queue();
            return;
        }
        if (!MargoDownloader.tryAcquireSlot())
        {
            event.reply(event.getClient().getWarning() + " " + msg(guild, user, "busy", MargoDownloader.SLOTS))
                    .setEphemeral(true).queue();
            return;
        }
        // 先記冷卻，避免同一個人連按兩次同時下載；失敗時會清掉
        MargoDownloader.markUsed(user.getIdLong());
        long limit = MargoDownloader.uploadLimitBytes(guild);

        event.deferReply().queue(
                hook -> WORKERS.execute(() -> work(event, hook, guild, user, query, limit)),
                failure -> {
                    MargoDownloader.releaseSlot();
                    MargoDownloader.clearCooldown(user.getIdLong());
                });
    }

    private void work(SlashCommandEvent event, InteractionHook hook, Guild guild, User user, String query, long limit)
    {
        MargoDownloader.Result result;
        try
        {
            result = MargoDownloader.download(bot.getConfig(), query, limit);
        }
        catch (MargoDownloader.DownloadException e)
        {
            MargoDownloader.clearCooldown(user.getIdLong());
            hook.editOriginal(event.getClient().getError() + " " + msg(guild, user, e.key, e.args))
                    .setAllowedMentions(Collections.emptyList()).queue();
            return;
        }
        catch (RuntimeException e)
        {
            LOG.warn("下載時發生錯誤", e);
            MargoDownloader.clearCooldown(user.getIdLong());
            hook.editOriginal(event.getClient().getError() + " " + msg(guild, user, "failed"))
                    .setAllowedMentions(Collections.emptyList()).queue();
            return;
        }
        finally
        {
            MargoDownloader.releaseSlot();
        }

        String source = msg(guild, user, "source." + result.source().key);
        String text = msg(guild, user, "done",
                MarkdownSanitizer.escape(result.title()),
                MargoDownloader.formatDuration(result.durationSeconds()),
                source);
        hook.editOriginal("🎵 " + text)
                .setFiles(FileUpload.fromData(result.file().toFile(), result.fileName()))
                .setAllowedMentions(Collections.emptyList())
                .queue(ok -> result.cleanup(), err -> {
                    LOG.warn("MP3 傳不上 Discord：{}", err.getMessage());
                    result.cleanup();
                    hook.editOriginal(event.getClient().getError() + " " + msg(guild, user, "uploadFailed"))
                            .setAllowedMentions(Collections.emptyList()).queue(null, ignored -> { });
                });
    }

    private String msg(Guild guild, User user, String key, Object... args)
    {
        return bot.msgFor(guild, user, "margo.download." + key, args);
    }
}
