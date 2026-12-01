package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.StorageSettings;
import dev.asaul.litematicainventories.DashboardMenuIcon;
import dev.asaul.litematicainventories.SettingsScreen;
import fi.dy.masa.litematica.gui.GuiMainMenu;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GuiMainMenu.class, remap = false)
public abstract class TileMainMenuMixin {
    @Shadow private int getButtonWidth() { throw new AssertionError(); }

    @Inject(method = "initGui", at = @At("RETURN"))
    private void storages$layout(CallbackInfo ci) {
        var menu = (GuiMainMenu) (Object) this;
        var settings = StorageSettings.INSTANCE;
        int width = menu.getScreenWidth();
        int height = menu.getScreenHeight();
        var client = Minecraft.getInstance();
        String utilsLabel = Component.translatable("litematicainventories.title").getString();
        int navigationWidth = getButtonWidth();
        int utilsX = 32 + navigationWidth;
        int utilsY = 52;
        int availableWidth = width - utilsX - 12;
        if (availableWidth < client.font.width(utilsLabel) + DashboardMenuIcon.INSTANCE.getWidth() + 12) {
            utilsX = 12;
            utilsY = 96;
            availableWidth = width - 24;
        }
        var utils = new ButtonGeneric(utilsX, utilsY, Math.min(navigationWidth, availableWidth), 20,
                utilsLabel, DashboardMenuIcon.INSTANCE);
        menu.addButton(utils, (button, mouse) -> client.setScreenAndShow(new SettingsScreen(menu)));
        if (settings.tileInterface) {
            var buttons = ((GuiBaseButtonsAccess) menu).storage$buttons();
            var navigation = buttons.stream()
                    .filter(button -> button.getY() != height - 26).toList();
            int columns = Math.clamp((width - 24) / 124, 1, 3);
            int tileWidth = Math.min(154, (width - 24 - (columns - 1) * 6) / columns);
            int left = (width - columns * tileWidth - (columns - 1) * 6) / 2;
            int rows = (navigation.size() + columns - 1) / columns;
            int tileHeight = Math.clamp((height - 68) / Math.max(1, rows) - 6, 20, 44);
            var font = client.font;
            for (int index = 0; index < navigation.size(); index++) {
                var button = navigation.get(index);
                button.setPosition(left + index % columns * (tileWidth + 6), 30 + index / columns * (tileHeight + 6));
                button.setWidth(tileWidth);
                button.setHeight(tileHeight);
                String title = ((ButtonLabelAccess) button).storages$label();
                if (font.width(title) > tileWidth - 24) {
                    button.setHoverStrings(title);
                    button.setDisplayString(font.plainSubstrByWidth(title, Math.max(0, tileWidth - 34)) + "…");
                }
            }
        }
        String label = Component.translatable(settings.tileInterface ? "ui.layout.utils" : "ui.layout.classic").getString();
        int buttonWidth = client.font.width(label) + 14;
        var layout = new ButtonGeneric(width - buttonWidth - 12, 5, buttonWidth, 20, label);
        menu.addButton(layout, (button, mouse) -> {
            settings.tileInterface = !settings.tileInterface;
            StorageSettings.save();
            menu.initGui();
        });
    }
}
