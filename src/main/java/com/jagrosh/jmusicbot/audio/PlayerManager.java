/*
 * Copyright 2018 John Grosh <john.a.grosh@gmail.com>.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Modified by the margo-music-bot project (2026): the proxy is now applied to the
 * YouTube source as well, and a global gain filter (-Dmargo.gain) was added.
 */
package com.jagrosh.jmusicbot.audio;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.DefaultAudioPlayerManager;
import net.dv8tion.jda.api.entities.Guild;
import org.apache.http.HttpHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.jagrosh.jmusicbot.Bot;
import com.jagrosh.jmusicbot.BotConfig;
import com.jagrosh.jmusicbot.utils.ProxyUtil;

/**
 *
 * @author John Grosh (john.a.grosh@gmail.com)
 */
public class PlayerManager extends DefaultAudioPlayerManager
{
    private final static Logger LOGGER = LoggerFactory.getLogger(PlayerManager.class);
    private final Bot bot;
    
    public PlayerManager(Bot bot)
    {
        this.bot = bot;
    }
    
    public void init()
    {
        BotConfig config = bot.getConfig();
        
        // Configure frame buffer for GC protection (default 2000ms = 2 seconds of audio buffered)
        setFrameBufferDuration(config.getFrameBufferMs());
        
        // Register transformative audio sources
        TransformativeAudioSourceManager.createTransforms(config.getTransforms())
                .forEach(this::registerSourceManager);

        // Register enabled audio sources with error handling
        for (AudioSource source : config.getEnabledAudioSources())
        {
            try
            {
                source.register(this, config);
                LOGGER.debug("Successfully registered audio source: {}", source.getConfigName());
            }
            catch (Exception e)
            {
                LOGGER.error("Failed to register audio source '{}': {}", 
                    source.getConfigName(), e.getMessage(), e);
            }
        }

        // 瑪格本機修改：代理要在「註冊完音源之後」才套用，而且要直接套到 YouTube 模組的連線管理器上。
        // 原版在註冊前呼叫 setHttpBuilderConfigurator，只會套用到當時已存在的音源（等於沒套）；
        // 而 YoutubeAudioSourceManager 沒有實作 HttpConfigurable，必須另外 configureBuilder。
        if (config.proxyLavaplayer() && config.hasProxy()) {
            HttpHost proxy = ProxyUtil.createApacheProxy(config);
            org.apache.http.client.CredentialsProvider credentials =
                    ProxyUtil.createApacheCredentials(config);
            java.util.function.Consumer<org.apache.http.impl.client.HttpClientBuilder> proxyConfigurator = builder -> {
                builder.setProxy(proxy);
                if (credentials != null) {
                    builder.setDefaultCredentialsProvider(credentials);
                }
            };
            setHttpBuilderConfigurator(proxyConfigurator);
            dev.lavalink.youtube.YoutubeAudioSourceManager yt = source(dev.lavalink.youtube.YoutubeAudioSourceManager.class);
            if (yt != null) {
                yt.getHttpInterfaceManager().configureBuilder(proxyConfigurator);
            }
            LOGGER.info("Lavaplayer configured to use proxy (incl. YouTube source): {}", ProxyUtil.describe(config));
        }
    }
    
    public Bot getBot()
    {
        return bot;
    }
    
    public boolean hasHandler(Guild guild)
    {
        return guild.getAudioManager().getSendingHandler()!=null;
    }
    
    public AudioHandler setUpHandler(Guild guild)
    {
        AudioHandler handler;
        if(guild.getAudioManager().getSendingHandler()==null)
        {
            AudioPlayer player = createPlayer();
            player.setVolume(bot.getSettingsManager().getSettings(guild).getVolume());
            // 瑪格本機修改：整體音量固定乘上 MARGO_GAIN，讓 /volume 的 100% 等於原本音量 × MARGO_GAIN。
            if (MARGO_GAIN != 1.0f) {
                player.setFilterFactory((track, format, output) ->
                        java.util.Collections.singletonList(new MargoGainFilter(output, MARGO_GAIN)));
            }
            handler = new AudioHandler(this, guild, player);
            player.addListener(handler);
            guild.getAudioManager().setSendingHandler(handler);
        }
        else
            handler = (AudioHandler) guild.getAudioManager().getSendingHandler();
        return handler;
    }


    // 瑪格本機修改：整體增益，預設 0.13（約原版音量的 13%）。可用 JVM 參數 -Dmargo.gain=0.3 之類調整，不用重新建置。
    private static final float MARGO_GAIN = parseMargoGain();

    private static float parseMargoGain()
    {
        try {
            float g = Float.parseFloat(System.getProperty("margo.gain", "0.13"));
            return (g > 0f && g <= 2f) ? g : 0.13f;
        } catch (NumberFormatException e) {
            return 0.13f;
        }
    }

    private static final class MargoGainFilter implements com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter
    {
        private final com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter downstream;
        private final float gain;

        MargoGainFilter(com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter downstream, float gain)
        {
            this.downstream = downstream;
            this.gain = gain;
        }

        @Override
        public void process(float[][] input, int offset, int length) throws InterruptedException
        {
            for (float[] channel : input) {
                for (int i = offset; i < offset + length; i++) {
                    channel[i] *= gain;
                }
            }
            downstream.process(input, offset, length);
        }

        @Override
        public void seekPerformed(long requestedTime, long providedTime) { }

        @Override
        public void flush() { }

        @Override
        public void close() { }
    }
}
