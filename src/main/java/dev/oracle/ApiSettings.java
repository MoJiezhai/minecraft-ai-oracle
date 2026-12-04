package dev.oracle;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.*;
import net.minecraft.util.FormattedCharSequence;

public class ApiSettings implements ClientModInitializer {
    public void onInitializeClient() {
        PhotoClient.register();
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof TitleScreen)
                Screens.getButtons(screen).add(Button.builder(Component.literal("神谕 API 设置"),
                    b -> client.setScreen(new Form(screen))).bounds(6, 6, 86, 20).build());
        });
    }

    private static final class Form extends Screen {
        final Screen parent;
        final Properties config = new Properties();
        final Path file = FabricLoader.getInstance().getConfigDir().resolve("ai_oracle.properties");
        String message = "";
        boolean readable = true;

        Form(Screen parent) {
            super(Component.literal("神谕 API 设置"));
            this.parent = parent;
            try (var reader = Files.newBufferedReader(file)) {
                config.load(reader);
            } catch (NoSuchFileException firstUse) {
                // Start with empty fields.
            } catch (IOException | IllegalArgumentException e) {
                readable = false;
                message = "无法读取已有配置，请检查配置文件。";
            }
        }

        private void field(String label, String property, int y) {
            int w = Math.min(300, width - 20);
            EditBox box = new EditBox(font, (width-w)/2, y, w, 18, Component.literal(label));
            box.setMaxLength(8192);
            box.setValue(config.getProperty(property, ""));
            if (property.equals("apiKey"))
                box.addFormatter((text, offset) -> FormattedCharSequence.forward("•".repeat(text.length()), Style.EMPTY));
            box.setResponder(value -> config.setProperty(property, value));
            addRenderableWidget(box);
        }

        protected void init() {
            int y = height/2 - 82;
            field("完整接口地址", "endpoint", y+30);
            field("模型 ID", "model", y+63);
            field("API 密钥", "apiKey", y+96);
            addRenderableWidget(Button.builder(Component.literal("保存"), b -> save())
                .bounds(width/2-99, y+144, 96, 20).build()).active = readable;
            addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(width/2+3, y+144, 96, 20).build());
        }

        private void save() {
            String endpoint = config.getProperty("endpoint", "").strip();
            try {
                URI uri = URI.create(endpoint);
                if (uri.getHost() == null || !("https".equals(uri.getScheme()) ||
                    ("http".equals(uri.getScheme()) && Set.of("localhost","127.0.0.1","[::1]").contains(uri.getHost()))))
                    throw new IllegalArgumentException();
            } catch (IllegalArgumentException e) {
                message = "请填写完整 HTTPS 地址，本机接口也可用 HTTP。";
                return;
            }
            if (config.getProperty("model", "").isBlank()) { message = "请填写模型 ID。"; return; }
            config.replaceAll((k,v) -> v.toString().strip());
            try {
                Files.createDirectories(file.getParent());
                Path temp = Files.createTempFile(file.getParent(), "ai_oracle-", ".tmp");
                try {
                    try (var writer = Files.newBufferedWriter(temp)) { config.store(writer, null); }
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(temp); }
                onClose();
            } catch (IOException e) { message = "保存失败，请检查配置目录的写入权限。"; }
        }

        public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
            super.render(g, mouseX, mouseY, delta);
            int y = height/2-82, x = (width-Math.min(300,width-20))/2;
            g.drawCenteredString(font, title, width/2, y, 0xffffffff);
            g.drawString(font, "完整接口地址（含 /chat/completions）", x, y+18, 0xffffffff);
            g.drawString(font, "模型 ID", x, y+51, 0xffffffff);
            g.drawString(font, "API 密钥", x, y+84, 0xffffffff);
            g.drawCenteredString(font, message.isEmpty() ? "用于本机世界。多人服务器由服主配置。" : message,
                width/2, y+125, message.isEmpty() ? 0xffcccccc : 0xffffaaaa);
        }

        public void onClose() { minecraft.setScreen(parent); }
    }
}
