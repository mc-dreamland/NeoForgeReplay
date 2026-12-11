package com.replaymod.core.utils;

import com.replaymod.replaystudio.data.ModInfo;

import java.util.Collection;

public class ModCompat {
    public static Collection<ModInfo> getInstalledNetworkMods() {
        return ModInfoGetter.getInstalledNetworkMods();
    }
}
