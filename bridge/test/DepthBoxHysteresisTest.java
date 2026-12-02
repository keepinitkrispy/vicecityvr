package vcvr.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public class DepthBoxHysteresisTest {
    private static final int[] FULL = {0, 0, Depth.RW - 1, Depth.RH - 1};
    private static final int[] PILLARBOX = {64, 0, Depth.RW - 65, Depth.RH - 1};

    private static void repeat(Depth depth, int[] box, int count) {
        for (int i = 0; i < count; i++) depth.updateBox(box);
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Depth depth = new Depth(Files.readAllBytes(Path.of(args[0])), 1);

        repeat(depth, PILLARBOX, 3);
        require(Arrays.equals(depth.box, PILLARBOX), "did not acquire pillarbox");

        for (int frame = 0; frame < 60; frame++) {
            depth.updateBox(frame % 3 == 2 ? FULL : PILLARBOX);
        }
        require(Arrays.equals(depth.box, PILLARBOX),
            "dark flicker incorrectly replaced the established crop");

        depth.updateBox(PILLARBOX);
        repeat(depth, FULL, Depth.FULL_FALLBACK_HOLD - 1);
        require(Arrays.equals(depth.box, PILLARBOX),
            "brief sustained fallback changed the crop too early");

        depth.updateBox(FULL);
        require(Arrays.equals(depth.box, FULL),
            "a sustained full-frame format change was not accepted");

        System.out.println("DepthBoxHysteresisTest passed");
    }
}
