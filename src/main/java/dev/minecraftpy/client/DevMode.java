package dev.minecraftpy.client;

import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode;

/** Holds the "Developer" game mode constant that SelectedGameModeMixin adds to the vanilla enum. */
public final class DevMode {
    public static SelectedGameMode DEVELOPER;

    private DevMode() {}
}