package io.github.samera2022.mousemacros.manager;

import io.github.samera2022.mousemacros.action.MouseAction;
import io.github.samera2022.mousemacros.Localizer;
import io.github.samera2022.mousemacros.action.PointOffSetAction;
import io.github.samera2022.mousemacros.config.ConfigManager;
import io.github.samera2022.mousemacros.constant.FileConsts;
import io.github.samera2022.mousemacros.ui.frame.MainFrame;

import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static io.github.samera2022.mousemacros.manager.LogManager.log;

public class MacroManager {
    private static boolean recording;
    private static boolean playing = false;
    private static boolean paused = false;
    private static final Object pauseLock = new Object();
    private static final List<MouseAction> actions = new ArrayList<>();
    private static long lastTime = 0;
    private static Thread playThread = null;
    private static final Object playThreadLock = new Object();

    private static int currentLoop = 0;
    private static int currentActionIndex = 0;

    /**
     * 使鼠标指针回到初始位置
     */
    private static boolean isResetPoint = false;
    /**
     * 是否使鼠标指针复位时应用偏移
     */
    private static List<PointOffSetAction> pointOffSetActions = new ArrayList<>();

    // 标记当前是否正在执行回放产生的输入
    private static volatile boolean isReplayingInput = false;

    private static void preciseSleep(long millis) throws InterruptedException {
        if (millis <= 0) {
            return;
        }
        long sleepFor = millis - 1;
        long spinFor = 1_000_000L;

        if (sleepFor > 0) {
            Thread.sleep(sleepFor);
        }

        long end = System.nanoTime() + spinFor;
        while (System.nanoTime() < end) {
            // Busy-wait
        }
    }

    public static void startRecording() {
        actions.clear();
        isResetPoint = false;
        recording = true;
        lastTime = System.currentTimeMillis();
        log(Localizer.get("log.start_recording"));
    }

    public static void stopRecording() {
        recording = false;
        log(Localizer.get("log.stop_recording_msg1") + actions.size() + Localizer.get("log.stop_recording_msg2"));
    }

    public static void play() {
        if (paused) {
            resume();
            return;
        }
        if (playing) {
            return;
        }
        if (actions.isEmpty()) {
            log(Localizer.get("log.no_recorded_actions"));
            return;
        }
        int repeatTime = 1;
        double repeatDelay = 0.0d;
        try {
            repeatTime = Integer.parseInt(ConfigManager.getString("repeat_times"));
            repeatDelay = Double.parseDouble(ConfigManager.getString("repeat_delay"));
            log(Localizer.getS("repeat_times") + ":" + repeatTime);
            log(Localizer.getS("repeat_delay") + ":" + repeatDelay);
            if (repeatTime <= 0) repeatTime = 1;
            if (repeatDelay < 0) repeatDelay = 0.0d;
        } catch (Exception e) {
            log(Localizer.get("log.invalid_config") + e.getMessage());
        }

        log(Localizer.get("log.start_playback"));
        playing = true;
        paused = false;
        currentLoop = 0;
        currentActionIndex = 0;

        int finalRepeatTime = repeatTime;
        double finalRepeatDelay = repeatDelay;
        synchronized (playThreadLock) {
            playThread = new Thread(() -> {
                String abortReason = "COMPLETED";
                try {
                    for (int i = 0; i < finalRepeatTime; i++) {
                        currentLoop = i;
                        if (!playing || Thread.interrupted()) {
                            abortReason = "INTERRUPTED";
                            return;
                        }

                        if(i > 0) { // First loop does not need to sleep
                            preciseSleep((long) (finalRepeatDelay * 1000)); // Sleep for the repeat delay
                        }
                        Point point = MouseInfo.getPointerInfo().getLocation();
                        for (int j = 0; j < actions.size(); j++) {
                            currentActionIndex = j;
                            MouseAction action = actions.get(j);

                            synchronized (pauseLock) {
                                while (paused) {
                                    pauseLock.wait();
                                }
                            }
                            if (!playing || Thread.interrupted()) {
                                abortReason = "INTERRUPTED";
                                return;
                            }

                            long sleepTime = ConfigManager.getBoolean("enable_quick_mode") ? 0 : action.delay;
                            preciseSleep(sleepTime);

                            isReplayingInput = true;
                            try {
                                action.perform();
                            } finally {
                                isReplayingInput = false;
                            }
                        }
                        if(isResetPoint){
                            for (PointOffSetAction pointOffSetAction : pointOffSetActions) {
                                if((currentLoop + 1) % pointOffSetAction.getHowEvery() == 0) {
                                    new MouseAction(point.x + pointOffSetAction.getX(), point.y + pointOffSetAction.getY(), 0, 0, 50).perform();
                                }
                            }
                        }
                    }
                } catch (InterruptedException e) {
                    abortReason = "INTERRUPTED";
                    log(Localizer.get("log.macro_aborted"));
                } catch (Exception e) {
                    abortReason = "EXCEPTION: " + e.getMessage();
                    log(Localizer.get("log.playback_error") + e.getMessage());
                } finally {
                    playing = false;
                    paused = false;
                    synchronized (playThreadLock) {
                        playThread = null;
                    }
                    if (abortReason.equals("COMPLETED")) {
                        log(Localizer.get("log.playback_complete"));
                    }
                    SwingUtilities.invokeLater(MainFrame.MAIN_FRAME::refreshSpecialTexts);
                }
            });
        }
        playThread.start();
    }

    public static boolean isRecording() {
        return recording;
    }

    public static boolean isPlaying() {
        return playing;
    }

    public static boolean isPaused() {
        return paused;
    }

    public static boolean isReplayingInput() {
        return isReplayingInput;
    }

    public static void pause() {
        if (playing && !paused) {
            paused = true;
            log(Localizer.get("log.macro_paused"));
            SwingUtilities.invokeLater(MainFrame.MAIN_FRAME::refreshSpecialTexts);
        }
    }

    public static void resume() {
        if (playing && paused) {
            synchronized (pauseLock) {
                paused = false;
                pauseLock.notifyAll();
            }
            log(Localizer.get("log.macro_resumed"));
            SwingUtilities.invokeLater(MainFrame.MAIN_FRAME::refreshSpecialTexts);
        }
    }

    public static void abort() {
        playing = false;
        paused = false;
        synchronized (pauseLock) {
            pauseLock.notifyAll();
        }
        Thread toInterrupt = null;
        synchronized (playThreadLock) {
            if (playThread != null && playThread.isAlive()) {
                log(Localizer.get("log.macro_aborted"));
                toInterrupt = playThread;
            }
        }
        if (toInterrupt != null) {
            toInterrupt.interrupt();
        }
        SwingUtilities.invokeLater(MainFrame.MAIN_FRAME::refreshSpecialTexts);
    }

    public static void recordAction(MouseAction action) {
        actions.add(action);
        lastTime = System.currentTimeMillis();
    }

    public static long getLastTime() {
        return lastTime;
    }

    public static void setLastTime(long t) {
        lastTime = t;
    }

    public static List<MouseAction> getActions() {
        return actions;
    }

    public static void saveToFile(Component parent) {
        JFileChooser chooser = new JFileChooser();
        if (ConfigManager.getBoolean("enable_default_storage")) {
            String defaultPath = ConfigManager.getString("default_mmc_storage_path");
            if (defaultPath != null && !defaultPath.isEmpty()) {
                File dir = new File(defaultPath);
                if (!dir.exists()) dir.mkdirs();
                chooser.setCurrentDirectory(dir);
            }
        } else {
            String lastSaveDir = CacheManager.cache.lastSaveDirectory;
            if (lastSaveDir != null && !lastSaveDir.isEmpty()) {
                File dir = new File(lastSaveDir);
                if (!dir.exists()) dir.mkdirs();
                chooser.setCurrentDirectory(dir);
            }
        }
        chooser.setFileFilter(FileConsts.MMC_FILTER);

        if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            File selectedFile = chooser.getSelectedFile();
            if (!selectedFile.getName().toLowerCase().endsWith(".mmc"))
                selectedFile = new File(selectedFile.getAbsolutePath() + ".mmc");

            CacheManager.cache.lastSaveDirectory = selectedFile.getParent();
            CacheManager.saveCache();
            if (CacheManager.cache.lastLoadDirectory == null || CacheManager.cache.lastLoadDirectory.isEmpty()) {
                CacheManager.cache.lastLoadDirectory = selectedFile.getParent();
                CacheManager.saveCache();
            }

            String content = actions.stream()
                    .map(a -> a.x + "," + a.y + "," + a.type + "," + a.button + "," + a.delay + "," + a.wheelAmount + "," + a.keyCode + "," + a.awtKeyCode)
                    .collect(Collectors.joining("\n"));

            try (PrintWriter out = new PrintWriter(selectedFile, StandardCharsets.UTF_8)) {
                out.print(content);
                log(Localizer.get("log.macro_saved") + chooser.getSelectedFile().getAbsolutePath());
            } catch (Exception ex) {
                log(Localizer.get("log.macro_saving_failed") + ex.getMessage());
            }
        }
    }

    public static void loadFromFile(Component parent) {
        JFileChooser chooser = new JFileChooser();
        if (ConfigManager.getBoolean("enable_default_storage")) {
            String defaultPath = ConfigManager.getString("default_mmc_storage_path");
            if (defaultPath != null && !defaultPath.isEmpty()) {
                File dir = new File(defaultPath);
                if (!dir.exists()) dir.mkdirs();
                chooser.setCurrentDirectory(dir);
            }
        } else {
            String lastLoadDir = CacheManager.cache.lastLoadDirectory;
            if (lastLoadDir != null && !lastLoadDir.isEmpty()) {
                File dir = new File(lastLoadDir);
                if (!dir.exists()) dir.mkdirs();
                chooser.setCurrentDirectory(dir);
            }
        }
        chooser.setFileFilter(FileConsts.MMC_FILTER);

        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            File selectedFile = chooser.getSelectedFile();
            CacheManager.cache.lastLoadDirectory = selectedFile.getParent();
            CacheManager.saveCache();
            if (CacheManager.cache.lastSaveDirectory == null || CacheManager.cache.lastSaveDirectory.isEmpty()) {
                CacheManager.cache.lastSaveDirectory = selectedFile.getParent();
                CacheManager.saveCache();
            }

            try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(selectedFile), StandardCharsets.UTF_8))) {
                String rawContent = in.lines().collect(Collectors.joining("\n"));

                MouseAction headAction = null;

                String[] lines = rawContent.split("\n");
                actions.clear();
                int lineNum = 0;
                for (String line : lines) {
                    lineNum++;
                    if(line == null || line.isEmpty() || line.startsWith("# ") || line.startsWith("-- ")){
                        continue;
                    }
                    // 特殊指令
                    if(line.startsWith("!")){
                        try {
                            String[] arr = line.substring(1,line.length()).trim().split(","); // "鼠标是否回到起点,每n次循环时应用偏移,回到起点时的偏移量x,回到起点时的偏移量y"
                            // 例：1,n1,x1,y1,n2,x2,y2
                            if (arr.length > 0){
                                if("1".equals(arr[0])){
                                    isResetPoint = true;
                                    if(arr.length >= 4){
                                        for (int i = 0; i < (arr.length - 1) / 3; i++) {
                                            pointOffSetActions.add(new PointOffSetAction(Integer.parseInt(arr[i+1]), Integer.parseInt(arr[i+2]), Integer.parseInt(arr[i+3])));
                                        }
                                    }else{
                                        pointOffSetActions.add(new PointOffSetAction());
                                    }
                                }else {
                                    isResetPoint = false;
                                }
                            }
                        }catch (Exception e){
                            log(Localizer.get("log.macro_loading_line_error") + lineNum + ": " + e.getMessage());
                        }

                    }else {
                        try {
                            String[] arr = line.split(",");
                            if (arr.length == 8) {
                                int x = Integer.parseInt(arr[0]);
                                int y = Integer.parseInt(arr[1]);
                                int type = Integer.parseInt(arr[2]);
                                int button = Integer.parseInt(arr[3]);
                                long delay = Long.parseLong(arr[4]);
                                int wheelAmount = Integer.parseInt(arr[5]);
                                int keyCode = Integer.parseInt(arr[6]);
                                int awtKeyCode = Integer.parseInt(arr[7]);
                                actions.add(new MouseAction(x, y, type, button, delay, wheelAmount, keyCode, awtKeyCode));
                            } else if (arr.length == 7) {
                                int x = Integer.parseInt(arr[0]);
                                int y = Integer.parseInt(arr[1]);
                                int type = Integer.parseInt(arr[2]);
                                int button = Integer.parseInt(arr[3]);
                                long delay = Long.parseLong(arr[4]);
                                int wheelAmount = Integer.parseInt(arr[5]);
                                int keyCode = Integer.parseInt(arr[6]);
                                actions.add(new MouseAction(x, y, type, button, delay, wheelAmount, keyCode, 0));
                            } else if (arr.length == 6) {
                                int x = Integer.parseInt(arr[0]);
                                int y = Integer.parseInt(arr[1]);
                                int type = Integer.parseInt(arr[2]);
                                int button = Integer.parseInt(arr[3]);
                                long delay = Long.parseLong(arr[4]);
                                int wheelAmount = Integer.parseInt(arr[5]);
                                actions.add(new MouseAction(x, y, type, button, delay, wheelAmount, 0, 0));
                            } else if (arr.length == 5) {
                                int x = Integer.parseInt(arr[0]);
                                int y = Integer.parseInt(arr[1]);
                                int type = Integer.parseInt(arr[2]);
                                int button = Integer.parseInt(arr[3]);
                                long delay = Long.parseLong(arr[4]);
                                actions.add(new MouseAction(x, y, type, button, delay, 0, 0, 0));
                            }
                        } catch (Exception ex) {
                            log(Localizer.get("log.macro_loading_line_error") + lineNum + ": " + ex.getMessage());
                        }
                    }
                    if(headAction != null) {
                        actions.add(headAction);
                    }
                }
                log(Localizer.get("log.macro_loaded_msg1") + selectedFile.getAbsolutePath() + " (" + actions.size() + " " + Localizer.get("log.macro_loaded_msg2") + ")");
            } catch (Exception ex) {
                log(Localizer.get("log.macro_loading_failed") + ex.getMessage());
            }
        }
    }
}