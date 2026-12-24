package dev.minecraftpy.client;

import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode;

/** Holds the "Progression" and "Sandbox" game mode constants that SelectedGameModeMixin adds to the vanilla enum. */
public final class DevMode {
    public static SelectedGameMode PROGRESSION;
    public static SelectedGameMode SANDBOX;

    private DevMode() {}
}
