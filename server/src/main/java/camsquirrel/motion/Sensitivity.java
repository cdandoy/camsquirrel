package camsquirrel.motion;

/** The number of connected cells that must change. The picture has 40 x 22 cells. */
public enum Sensitivity {
    OFF(Integer.MAX_VALUE), LOW(16), MEDIUM(7), HIGH(3);

    final int cells;

    Sensitivity(int cells) {
        this.cells = cells;
    }
}
