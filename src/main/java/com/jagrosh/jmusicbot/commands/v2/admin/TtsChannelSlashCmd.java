/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.commands.v2.admin;

import com.jagrosh.jdautilities.command.SlashCommandEvent;
import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.commands.v2.AdminSlashCommand;
import com.jagrosh.jmusicbot.margo.MargoTts;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;

import java.util.Collections;

/**
 * 瑪格本機修改：設定朗讀頻道（中文介面「朗讀頻道」）。不選頻道就是取消。
 * 在朗讀頻道打字、而且人在語音頻道的話，瑪格會在語音頻道念出來（她在放歌時不念）。
 */
public class TtsChannelSlashCmd extends AdminSlashCommand
{
    public TtsChannelSlashCmd(Bot bot)
    {
        super(bot);
        this.name = "ttschannel";
        this.help = "sets a text channel whose messages are read aloud in voice (leave empty to clear)";
        this.options = Collections.singletonList(
                new OptionData(OptionType.CHANNEL, "channel",
                        "the text channel to read aloud (leave empty to clear)", false)
                        .setChannelTypes(ChannelType.TEXT, ChannelType.VOICE, ChannelType.STAGE)
        );
        this.aliases = bot.getConfig().getAliases(this.name);
    }

    @Override
    public void doAdminCommand(SlashCommandEvent event)
    {
        if (!MargoTts.isSupported())
        {
            event.reply(event.getClient().getError() + " " + bot.msg(event.getGuild(), "margo.tts.unsupported"))
                    .setEphemeral(true).queue();
            return;
        }
        if (!MargoTts.isConfigured())
        {
            event.reply(event.getClient().getError() + " " + bot.msg(event.getGuild(), "margo.tts.notConfigured"))
                    .setEphemeral(true).queue();
            return;
        }
        if (event.getOption("channel") == null)
        {
            MargoTts.setChannel(event.getGuild(), null);
            event.reply(event.getClient().getSuccess() + " " + bot.msg(event.getGuild(), "margo.tts.cleared")).queue();
            return;
        }
        GuildChannel channel = event.getOption("channel").getAsChannel();
        if (!(channel instanceof GuildMessageChannel))
        {
            event.reply(event.getClient().getError() + " " + bot.msg(event.getGuild(), "margo.tts.mustBeText"))
                    .setEphemeral(true).queue();
            return;
        }
        GuildMessageChannel text = (GuildMessageChannel) channel;
        MargoTts.setChannel(event.getGuild(), text);
        event.reply(event.getClient().getSuccess() + " " + bot.msg(event.getGuild(), "margo.tts.set",
                text.getAsMention(),
                String.format("%,d", MargoTts.usedThisMonth()),
                String.format("%,d", MargoTts.monthlyLimit()))).queue();
    }
}
