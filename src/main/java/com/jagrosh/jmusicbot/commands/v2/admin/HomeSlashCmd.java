/*
 * Part of the margo-music-bot project (2026), a modified NextVoiceCord.
 * Licensed under the Apache License, Version 2.0.
 */
package com.jagrosh.jmusicbot.commands.v2.admin;

import com.jagrosh.jdautilities.command.SlashCommandEvent;
import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.commands.v2.AdminSlashCommand;
import com.jagrosh.jmusicbot.margo.MargoHome;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.middleman.AudioChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;

import java.util.Collections;

/**
 * 瑪格本機修改：設定掛機頻道（瑪格沒在別的語音頻道時，會自己回來這裡待著）。
 */
public class HomeSlashCmd extends AdminSlashCommand
{
    public HomeSlashCmd(Bot bot)
    {
        super(bot);
        this.name = "home";
        this.help = "sets a voice channel the bot returns to and stays in (leave empty to clear)";
        this.options = Collections.singletonList(
                new OptionData(OptionType.CHANNEL, "channel", "the voice channel to stay in (leave empty to clear)", false)
                        .setChannelTypes(ChannelType.VOICE, ChannelType.STAGE)
        );
        this.aliases = bot.getConfig().getAliases(this.name);
    }

    @Override
    public void doAdminCommand(SlashCommandEvent event)
    {
        if (event.getOption("channel") == null)
        {
            MargoHome.set(event.getGuild(), null);
            event.reply(event.getClient().getSuccess() + " " + bot.msg(event.getGuild(), "margo.home.cleared")).queue();
            return;
        }
        GuildChannel channel = event.getOption("channel").getAsChannel();
        if (!(channel instanceof AudioChannel))
        {
            event.reply(event.getClient().getError() + " " + bot.msg(event.getGuild(), "settings.voiceChannel.mustBeVoice"))
                    .setEphemeral(true).queue();
            return;
        }
        AudioChannel audio = (AudioChannel) channel;
        MargoHome.set(event.getGuild(), audio);
        event.reply(event.getClient().getSuccess() + " " + bot.msg(event.getGuild(), "margo.home.set", audio.getAsMention())).queue();
    }
}
