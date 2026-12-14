package dev.asaul.litematicainventories.mixin;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonParser;

import fi.dy.masa.malilib.util.i18n.i18nLang;

import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

@Mixin(value = i18nLang.class, remap = false)
public abstract class LitematicaRussianMixin {
    @Shadow private ImmutableMap<String, String> map;

    @ModifyArg(
            method = "load",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Ljava/lang/Class;getResourceAsStream(Ljava/lang/String;)Ljava/io/InputStream;"))
    private static String storages$baseRussian(String path) {
        if (path.endsWith("/litematica/lang/rpr.json"))
            return path.replace("rpr.json", "ru_ru.json");
        return path;
    }

    @Inject(method = "load", at = @At("RETURN"))
    private static void storages$patchIndependentLanguage(
            String base, String language, CallbackInfoReturnable<i18nLang> ci) {
        var loaded = ci.getReturnValue();
        if (loaded == null
                || !(language.equals("ru_ru") || language.equals("rpr"))
                || !base.contains("/litematica/")) return;
        try (var stream =
                        LitematicaRussianMixin.class.getResourceAsStream(
                                "/resourcepacks/litematica_ru/assets/litematica/lang/ru_ru.json");
                var historical =
                        language.equals("rpr")
                                ? LitematicaRussianMixin.class.getResourceAsStream(
                                        "/resourcepacks/litematica_ru/assets/litematica/lang/rpr.json")
                                : null) {
            if (stream == null) return;
            var translated =
                    JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                            .getAsJsonObject();
            var target = (LitematicaRussianMixin) (Object) loaded;
            var merged = new java.util.HashMap<>(target.map);
            translated
                    .entrySet()
                    .forEach(entry -> merged.put(entry.getKey(), entry.getValue().getAsString()));
            if (historical != null) {
                var oldSpelling =
                        JsonParser.parseReader(
                                        new InputStreamReader(historical, StandardCharsets.UTF_8))
                                .getAsJsonObject();
                for (String key : translated.keySet()) {
                    if ((key.startsWith("litematica.gui.label.material_list.")
                                    || key.startsWith("litematica.gui.label.schematic_verifier"))
                            && oldSpelling.has(key)) {
                        merged.put(key, oldSpelling.get(key).getAsString());
                    }
                }
            }
            target.map = ImmutableMap.copyOf(merged);
        } catch (java.io.IOException | RuntimeException ex) {
            LoggerFactory.getLogger("StoragesPlus")
                    .warn("Unable to apply Litematica Russian translations", ex);
        }
    }
}
