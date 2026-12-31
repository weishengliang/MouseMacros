package io.github.samera2022.mousemacros.action;

/**
 * 宏结束时鼠标指针偏移处理信息
 */
public class PointOffSetAction {

    private int howEvery; // 每几循环应用偏移
    private int x; // 偏移量x
    private int y; // 偏移量y

    public PointOffSetAction(int howEvery, int x, int y) {
        this.x = x;
        this.y = y;
        this.howEvery = howEvery;
    }

    public PointOffSetAction(){
        this.howEvery = 1;
        this.x = 0;
        this.y = 0;
    }

    public int getX() {
        return x;
    }
    public int getY() {
        return y;
    }
    public int getHowEvery() {
        return howEvery;
    }
}
