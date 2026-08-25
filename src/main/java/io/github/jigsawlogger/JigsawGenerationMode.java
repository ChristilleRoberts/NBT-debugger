package io.github.jigsawlogger;

/**
 * Process-wide generation mode selected from the Alt+J HUD.
 *
 * Minecraft single-player runs the client and integrated server in the same
 * process, so the server-side Jigsaw mixin can read this value without adding
 * a networking dependency to this loader-only mod.
 */
public final class JigsawGenerationMode {
    private static volatile Mode current = Mode.GAME_DEFAULT;

    private JigsawGenerationMode() {
    }

    public static Mode current() {
        return current;
    }

    public static void set(Mode mode) {
        current = mode == null ? Mode.GAME_DEFAULT : mode;
    }

    public static Mode toggle() {
        current = current == Mode.GAME_DEFAULT
                ? Mode.SIMULATE_NATURAL
                : Mode.GAME_DEFAULT;
        return current;
    }

    public static boolean isSimulateNatural() {
        return current == Mode.SIMULATE_NATURAL;
    }

    public enum Mode {
        GAME_DEFAULT("游戏默认"),
        SIMULATE_NATURAL("模拟自然");

        private final String displayName;

        Mode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }
}
