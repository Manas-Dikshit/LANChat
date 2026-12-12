package utils;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;

/** Dark, minimal Swing theme shared by the server dashboard and the client. */
public final class Theme {

    public static final Color BG = new Color(0x121417);
    public static final Color PANEL = new Color(0x1B1E23);
    public static final Color PANEL_ALT = new Color(0x23272E);
    public static final Color BORDER = new Color(0x2E343C);
    public static final Color TEXT = new Color(0xE6E9EE);
    public static final Color MUTED = new Color(0x8B93A1);
    public static final Color ACCENT = new Color(0x3B82F6);
    public static final Color ACCENT_SOFT = new Color(0x93C5FD);
    public static final Color SUCCESS = new Color(0x22C55E);
    public static final Color WARNING = new Color(0xF59E0B);
    public static final Color DANGER = new Color(0xEF4444);
    public static final Color PRIVATE = new Color(0xC4A1FF);
    public static final Color NEUTRAL_BUTTON = new Color(0x343A44);

    private Theme() {
    }

    public static Font font(int style, int size) {
        return new Font(Font.SANS_SERIF, style, size);
    }

    /** Installs the cross-platform look and feel and dark defaults for dialogs and lists. */
    public static void install() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {
            // keep the default look and feel
        }
        put("Panel.background", PANEL);
        put("OptionPane.background", PANEL);
        put("OptionPane.messageForeground", TEXT);
        put("OptionPane.foreground", TEXT);
        put("Label.foreground", TEXT);
        put("Button.background", NEUTRAL_BUTTON);
        put("Button.foreground", TEXT);
        put("Button.select", BORDER);
        put("Button.disabledText", MUTED);
        UIManager.put("Button.gradient", null);
        put("TextField.background", PANEL_ALT);
        put("TextField.foreground", TEXT);
        put("TextField.caretForeground", TEXT);
        put("ComboBox.background", PANEL_ALT);
        put("ComboBox.foreground", TEXT);
        put("ComboBox.selectionBackground", ACCENT);
        put("ComboBox.selectionForeground", Color.WHITE);
        put("ComboBox.buttonBackground", NEUTRAL_BUTTON);
        put("List.background", PANEL_ALT);
        put("List.foreground", TEXT);
        put("List.selectionBackground", new Color(0x1E3A5F));
        put("List.selectionForeground", Color.WHITE);
        put("ToolTip.background", PANEL_ALT);
        put("ToolTip.foreground", TEXT);
        UIManager.put("defaultFont", font(Font.PLAIN, 13));
    }

    private static void put(String key, Color color) {
        UIManager.put(key, new ColorUIResource(color));
    }

    // ------------------------------------------------------------------ factories

    public static RoundedButton button(String text, Color base) {
        return new RoundedButton(text, base);
    }

    public static JLabel label(String text, int style, int size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font(style, size));
        l.setForeground(color);
        return l;
    }

    public static JTextField field(int columns) {
        JTextField f = new JTextField(columns);
        styleField(f);
        return f;
    }

    public static HintTextField hintField(String hint, int columns) {
        HintTextField f = new HintTextField(hint, columns);
        styleField(f);
        return f;
    }

    public static void styleField(JTextField f) {
        f.setBackground(PANEL_ALT);
        f.setForeground(TEXT);
        f.setCaretColor(TEXT);
        f.setDisabledTextColor(MUTED);
        f.setSelectionColor(ACCENT);
        f.setSelectedTextColor(Color.WHITE);
        f.setFont(font(Font.PLAIN, 13));
        f.setBorder(fieldBorder(BORDER));
        f.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                f.setBorder(fieldBorder(ACCENT));
            }

            @Override
            public void focusLost(FocusEvent e) {
                f.setBorder(fieldBorder(BORDER));
            }
        });
    }

    private static Border fieldBorder(Color line) {
        return BorderFactory.createCompoundBorder(new LineBorder(line, 1, true), new EmptyBorder(6, 10, 6, 10));
    }

    /** A titled card with a muted caption, used on the server dashboard. */
    public static JPanel card(String title, JComponent content) {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(PANEL);
        p.setBorder(BorderFactory.createCompoundBorder(new LineBorder(BORDER, 1, true), new EmptyBorder(12, 14, 12, 14)));
        p.add(label(title, Font.BOLD, 11, MUTED), BorderLayout.NORTH);
        p.add(content, BorderLayout.CENTER);
        return p;
    }

    public static JScrollPane scroll(Component view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(view.getBackground());
        sp.setBackground(PANEL);
        styleBar(sp.getVerticalScrollBar());
        styleBar(sp.getHorizontalScrollBar());
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setCorner(JScrollPane.UPPER_RIGHT_CORNER, cornerFill());
        sp.setCorner(JScrollPane.LOWER_RIGHT_CORNER, cornerFill());
        return sp;
    }

    private static JPanel cornerFill() {
        JPanel p = new JPanel();
        p.setBackground(PANEL);
        return p;
    }

    private static void styleBar(JScrollBar bar) {
        bar.setUI(new DarkScrollBarUI());
        bar.setBackground(PANEL);
        bar.setPreferredSize(bar.getOrientation() == JScrollBar.VERTICAL ? new Dimension(10, 10) : new Dimension(10, 10));
    }

    // ------------------------------------------------------------------ components

    /** Flat rounded button that works with the dark theme (disabled state included). */
    @SuppressWarnings("serial")
    public static final class RoundedButton extends JButton {
        private final Color base;

        RoundedButton(String text, Color base) {
            super(text);
            this.base = base;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setForeground(Color.WHITE);
            setFont(font(Font.BOLD, 12));
            setBorder(new EmptyBorder(8, 16, 8, 16));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color fill;
            if (!isEnabled()) {
                fill = PANEL_ALT;
            } else if (getModel().isPressed()) {
                fill = base.darker();
            } else if (getModel().isRollover()) {
                fill = lighten(base);
            } else {
                fill = base;
            }
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g2.dispose();
            super.paintComponent(g);
        }

        private static Color lighten(Color c) {
            return new Color(Math.min(255, c.getRed() + 22), Math.min(255, c.getGreen() + 22), Math.min(255, c.getBlue() + 22));
        }
    }

    /** Text field that shows a grey hint while empty. */
    @SuppressWarnings("serial")
    public static final class HintTextField extends JTextField {
        private final String hint;

        HintTextField(String hint, int columns) {
            super(columns);
            this.hint = hint;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getText().isEmpty() && isEnabled()) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(MUTED);
                g2.setFont(getFont());
                FontMetrics fm = g2.getFontMetrics();
                Insets in = getInsets();
                g2.drawString(hint, in.left, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g2.dispose();
            }
        }
    }

    /** Small coloured circle used as a connection status indicator. */
    @SuppressWarnings("serial")
    public static final class StatusDot extends JComponent {
        private Color color = MUTED;

        public StatusDot() {
            setPreferredSize(new Dimension(14, 14));
            setMinimumSize(new Dimension(14, 14));
        }

        public void setColor(Color c) {
            color = c;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.fillOval(2, 2, 10, 10);
            g2.dispose();
        }
    }

    /** Dot icon for list entries. */
    public static final class DotIcon implements Icon {
        private final Color color;

        public DotIcon(Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.fillOval(x, y + 1, 8, 8);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 14;
        }

        @Override
        public int getIconHeight() {
            return 10;
        }
    }

    /** Rounded accent square with initials, used as the application logo. */
    @SuppressWarnings("serial")
    public static final class LogoBadge extends JComponent {
        private final String text;

        public LogoBadge(String text) {
            this.text = text;
            setPreferredSize(new Dimension(34, 34));
            setMinimumSize(new Dimension(34, 34));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(ACCENT);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
            g2.setColor(Color.WHITE);
            g2.setFont(font(Font.BOLD, 14));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }

    private static final class DarkScrollBarUI extends BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = new Color(0x3A4048);
            thumbHighlightColor = thumbColor;
            thumbDarkShadowColor = thumbColor;
            thumbLightShadowColor = thumbColor;
            trackColor = PANEL;
            trackHighlightColor = PANEL;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        private static JButton zeroButton() {
            JButton b = new JButton();
            Dimension zero = new Dimension(0, 0);
            b.setPreferredSize(zero);
            b.setMinimumSize(zero);
            b.setMaximumSize(zero);
            return b;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            g.setColor(PANEL);
            g.fillRect(r.x, r.y, r.width, r.height);
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty() || !scrollbar.isEnabled()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(thumbColor);
            g2.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 8, 8);
            g2.dispose();
        }
    }
}
