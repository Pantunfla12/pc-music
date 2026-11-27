package dev.pcmusic;

import com.mojang.logging.LogUtils;
import dev.pcmusic.client.PcMusicClient;
import dev.pcmusic.client.PcMusicSettingsScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import org.slf4j.Logger;

@Mod(value = PcMusic.MODID, dist = Dist.CLIENT)
public final class PcMusic {
    public static final String MODID = "pcmusic";
    public static final Logger LOGGER = LogUtils.getLogger();

    public PcMusic(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, PcMusicConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new PcMusicSettingsScreen(parent));
        PcMusicClient.init(modBus);
    }
}
