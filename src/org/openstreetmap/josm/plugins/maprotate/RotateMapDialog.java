package org.openstreetmap.josm.plugins.maprotate;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.util.Hashtable;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.WindowConstants;

/**
 * Compact non-modal control panel: live angle slider, exact angle spinner, preset
 * angles, compass visibility and reset. It is placed at the right edge of the JOSM
 * window, below the compass, so the map stays usable while it is open.
 */
final class RotateMapDialog extends JDialog {

    private static final int[] PRESETS = {0, 15, 30, 45, 90, -15, -30, -45, -90, 180};
    private static final int CONTENT_WIDTH = 292;

    private final MapRotateController controller;
    private final JLabel angleLabel = new JLabel("", SwingConstants.CENTER);
    private final JSlider slider = new JSlider(-180, 180, 0);
    private final JSpinner spinner = new JSpinner(new SpinnerNumberModel(0, -180, 180, 1));
    private final JCheckBox compassCheck = new JCheckBox("Показывать компас");
    private final Consumer<Integer> angleListener = this::onControllerAngle;
    private boolean syncing;

    RotateMapDialog(Window owner, MapRotateController controller) {
        super(owner, "Поворот карты", ModalityType.MODELESS);
        this.controller = controller;
        setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        setResizable(false);
        buildUi();
        controller.addAngleListener(angleListener);
        syncFromController();
        pack();
        positionNearOwner(owner);
    }

    private void buildUi() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        angleLabel.setFont(angleLabel.getFont().deriveFont(Font.BOLD, 20f));
        angleLabel.setForeground(new Color(0x1F, 0x4E, 0x79));
        angleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        root.add(angleLabel);
        root.add(Box.createVerticalStrut(4));

        slider.setMajorTickSpacing(45);
        slider.setMinorTickSpacing(15);
        slider.setPaintTicks(true);
        slider.setPaintLabels(true);
        slider.setPaintTrack(true);
        slider.setSnapToTicks(false);
        Hashtable<Integer, JLabel> labels = new Hashtable<>();
        for (int v : new int[] {-180, -90, 0, 90, 180}) {
            JLabel l = new JLabel(v == 0 ? "0°" : (v > 0 ? "+" + v + "°" : v + "°"));
            l.setFont(l.getFont().deriveFont(9.5f));
            labels.put(v, l);
        }
        slider.setLabelTable(labels);
        slider.setAlignmentX(Component.CENTER_ALIGNMENT);
        Dimension sliderSize = new Dimension(CONTENT_WIDTH, 48);
        slider.setPreferredSize(sliderSize);
        slider.setMaximumSize(sliderSize);
        slider.getAccessibleContext().setAccessibleName("Угол поворота карты");
        slider.addChangeListener(e -> {
            if (syncing) {
                return;
            }
            controller.setAngle(slider.getValue());
        });
        root.add(slider);
        root.add(Box.createVerticalStrut(2));

        JPanel exact = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 1));
        exact.setAlignmentX(Component.CENTER_ALIGNMENT);
        exact.add(new JLabel("Угол:"));
        JSpinner.NumberEditor editor = new JSpinner.NumberEditor(spinner, "0");
        spinner.setEditor(editor);
        Dimension sd = spinner.getPreferredSize();
        spinner.setPreferredSize(new Dimension(Math.max(58, sd.width), sd.height));
        spinner.getAccessibleContext().setAccessibleName("Точный угол поворота");
        spinner.addChangeListener(e -> {
            if (syncing) {
                return;
            }
            controller.setAngle(((Number) spinner.getValue()).intValue());
        });
        exact.add(spinner);
        exact.add(new JLabel("° (по часовой)"));
        root.add(exact);
        root.add(Box.createVerticalStrut(6));

        JPanel presets = new JPanel(new GridLayout(2, 5, 4, 4));
        presets.setBorder(BorderFactory.createTitledBorder("Готовые углы"));
        presets.setAlignmentX(Component.CENTER_ALIGNMENT);
        Dimension presetsSize = new Dimension(CONTENT_WIDTH, 78);
        presets.setPreferredSize(presetsSize);
        presets.setMaximumSize(presetsSize);
        for (int preset : PRESETS) {
            JButton b = new JButton(formatShort(preset));
            b.setFocusable(false);
            b.setMargin(new java.awt.Insets(1, 1, 1, 1));
            b.setToolTipText("Повернуть карту на " + formatShort(preset));
            b.addActionListener(e -> controller.setAngle(preset));
            presets.add(b);
        }
        root.add(presets);
        root.add(Box.createVerticalStrut(6));

        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setAlignmentX(Component.CENTER_ALIGNMENT);
        Dimension rowSize = new Dimension(CONTENT_WIDTH, 28);
        row.setPreferredSize(rowSize);
        row.setMaximumSize(rowSize);
        JButton reset = new JButton("Север вверх (0°)");
        reset.setFocusable(false);
        reset.setToolTipText("Сбросить поворот: север снова сверху");
        reset.addActionListener(e -> controller.setAngle(0));
        row.add(reset, BorderLayout.WEST);
        compassCheck.setFocusable(false);
        compassCheck.setSelected(controller.isCompassVisible());
        compassCheck.addActionListener(e -> controller.setCompassVisible(compassCheck.isSelected()));
        row.add(compassCheck, BorderLayout.EAST);
        root.add(row);
        root.add(Box.createVerticalStrut(6));

        JLabel hint = new JLabel("<html><div style='width:286px'>"
                + "Тяните компас на карте, чтобы менять угол. Колесо мыши над компасом — шаг 5°, "
                + "двойной щелчок — север вверх. Поворот действует сразу на все слои; данные карты не меняются. "
                + "Надписи остаются горизонтальными, кроме названий вдоль дорог; текст растровых подложек вращается с ними."
                + "</div></html>");
        hint.setFont(hint.getFont().deriveFont(10.5f));
        hint.setForeground(new Color(0x66, 0x66, 0x66));
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        root.add(hint);

        setContentPane(root);
    }

    private void onControllerAngle(int angle) {
        syncFromController();
    }

    private void syncFromController() {
        syncing = true;
        try {
            int a = controller.getAngle();
            angleLabel.setText("Поворот: " + formatAngle(a));
            if (slider.getValue() != a) {
                slider.setValue(a);
            }
            if (((Number) spinner.getValue()).intValue() != a) {
                spinner.setValue(a);
            }
            if (compassCheck.isSelected() != controller.isCompassVisible()) {
                compassCheck.setSelected(controller.isCompassVisible());
            }
        } finally {
            syncing = false;
        }
    }

    private static String formatAngle(int angle) {
        if (angle == 0) {
            return "0°";
        }
        return angle > 0 ? "+" + angle + "°" : angle + "°";
    }

    private static String formatShort(int angle) {
        return angle > 0 ? "+" + angle + "°" : angle + "°";
    }

    private void positionNearOwner(Window owner) {
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        if (owner == null) {
            setLocationRelativeTo(null);
            return;
        }
        // Right edge of the JOSM window, below the compass (compass occupies top-right of map).
        Point p = new Point(owner.getX() + owner.getWidth() - getWidth() - 10, owner.getY() + 186);
        if (p.x + getWidth() > screen.x + screen.width - 8) {
            p.x = screen.x + screen.width - getWidth() - 8;
        }
        if (p.x < screen.x + 8) {
            p.x = screen.x + 8;
        }
        if (p.y + getHeight() > screen.y + screen.height - 8) {
            p.y = screen.y + screen.height - getHeight() - 8;
        }
        if (p.y < screen.y + 8) {
            p.y = screen.y + 8;
        }
        setLocation(p);
    }

    @Override
    public void dispose() {
        controller.removeAngleListener(angleListener);
        super.dispose();
    }
}
