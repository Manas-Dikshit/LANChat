package client;

import model.ChatMessage;
import utils.DateTimeUtils;
import utils.Discovery;
import utils.Theme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Client window. Start with {@code java -cp out client.ChatGUI}.
 *
 * <p>All network work happens in {@link ChatClient}'s background threads. Every
 * callback from there is forwarded with {@code SwingUtilities.invokeLater}, so
 * the event dispatch thread never blocks on the network.
 */
@SuppressWarnings("serial")
public final class ChatGUI extends JFrame implements ChatClientListener {

    private static final long serialVersionUID = 1L;
    private static final int MAX_DOC_CHARS = 300_000;
    private static final Pattern PM_PREFIX = Pattern.compile("^/(?:msg|w|pm)\\s+(\\w+)\\s+");
    private static final Color[] NAME_COLORS = {
            new Color(0x7DD3FC), new Color(0x86EFAC), new Color(0xFCD34D), new Color(0xFDA4AF),
            new Color(0xA5B4FC), new Color(0x5EEAD4), new Color(0xFDBA74), new Color(0xF0ABFC)};
    private static final String DEFAULT_TIP = "Tip: /msg <user> <text> sends a private message. /help lists commands.";

    private final ChatClient client = new ChatClient(this);

    private final Theme.HintTextField hostField = Theme.hintField("e.g. 192.168.1.10", 12);
    private final JTextField portField = Theme.field(5);
    private final Theme.HintTextField userField = Theme.hintField("3-16 letters, digits, _", 10);
    private final Theme.RoundedButton connectButton = Theme.button("Connect", Theme.ACCENT);
    private final Theme.RoundedButton disconnectButton = Theme.button("Disconnect", Theme.DANGER);
    private final Theme.RoundedButton reconnectButton = Theme.button("Reconnect", Theme.NEUTRAL_BUTTON);
    private final Theme.RoundedButton discoverButton = Theme.button("Discover", Theme.NEUTRAL_BUTTON);

    private final JLabel sidebarUser = Theme.label("-", Font.BOLD, 16, Theme.TEXT);
    private final Theme.StatusDot sidebarDot = new Theme.StatusDot();
    private final JLabel sidebarStatus = Theme.label("DISCONNECTED", Font.BOLD, 12, Theme.MUTED);
    private final JLabel onlineCount = Theme.label("0", Font.BOLD, 12, Theme.MUTED);
    private final DefaultListModel<String> userModel = new DefaultListModel<>();
    private final JList<String> userList = new JList<>(userModel);

    private final JTextPane chatPane = new JTextPane();
    private final StyledDocument doc = chatPane.getStyledDocument();
    private JScrollPane chatScroll;
    private final Theme.HintTextField inputField = Theme.hintField("Type a message and press Enter...", 30);
    private final Theme.RoundedButton sendButton = Theme.button("Send", Theme.ACCENT);
    private final JLabel tipLabel = Theme.label(DEFAULT_TIP, Font.PLAIN, 12, Theme.MUTED);
    private final JLabel bottomStatus = Theme.label("Disconnected", Font.PLAIN, 12, Theme.MUTED);

    private String paneOwner;

    public ChatGUI() {
        super("LAN Chat");
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        getContentPane().setBackground(Theme.BG);
        setLayout(new BorderLayout());
        add(buildSidebar(), BorderLayout.WEST);
        add(buildMain(), BorderLayout.CENTER);
        setMinimumSize(new Dimension(900, 580));
        setSize(1060, 700);
        setLocationRelativeTo(null);
        portField.setText(Integer.toString(5000));
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                client.shutdown();
                dispose();
                System.exit(0);
            }
        });
        applyState(ConnectionState.DISCONNECTED, "Disconnected");
    }

    // ------------------------------------------------------------------ layout

    private static <T extends JComponent> T left(T c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        return c;
    }

    private JPanel buildSidebar() {
        JPanel side = new JPanel(new BorderLayout());
        side.setBackground(Theme.PANEL);
        side.setPreferredSize(new Dimension(240, 100));
        side.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER));

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBorder(new EmptyBorder(18, 18, 8, 18));

        JPanel logo = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        logo.setOpaque(false);
        logo.add(new Theme.LogoBadge("LC"));
        logo.add(Theme.label("LAN CHAT", Font.BOLD, 18, Theme.TEXT));
        top.add(left(logo));
        top.add(Box.createVerticalStrut(22));
        top.add(left(Theme.label("SIGNED IN AS", Font.BOLD, 11, Theme.MUTED)));
        top.add(Box.createVerticalStrut(4));
        top.add(left(sidebarUser));
        top.add(Box.createVerticalStrut(14));
        top.add(left(Theme.label("CONNECTION", Font.BOLD, 11, Theme.MUTED)));
        top.add(Box.createVerticalStrut(4));
        JPanel status = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        status.setOpaque(false);
        status.add(sidebarDot);
        status.add(sidebarStatus);
        top.add(left(status));
        top.add(Box.createVerticalStrut(18));
        JPanel online = new JPanel(new BorderLayout());
        online.setOpaque(false);
        online.add(Theme.label("ONLINE USERS", Font.BOLD, 11, Theme.MUTED), BorderLayout.WEST);
        online.add(onlineCount, BorderLayout.EAST);
        online.setMaximumSize(new Dimension(Integer.MAX_VALUE, 20));
        top.add(left(online));
        side.add(top, BorderLayout.NORTH);

        userList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        userList.setBackground(Theme.PANEL);
        userList.setFont(Theme.font(Font.PLAIN, 14));
        userList.setFixedCellHeight(30);
        userList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, false);
                String name = (String) value;
                boolean me = name.equalsIgnoreCase(client.getUsername());
                setText(me ? name + "  (you)" : name);
                setIcon(new Theme.DotIcon(Theme.SUCCESS));
                setForeground(me ? Theme.ACCENT_SOFT : Theme.TEXT);
                setBackground(selected ? new Color(0x1E3A5F) : Theme.PANEL);
                setBorder(new EmptyBorder(0, 14, 0, 8));
                return this;
            }
        });
        userList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    startPrivateMessage(userList.getSelectedValue());
                }
            }
        });
        JScrollPane sp = Theme.scroll(userList);
        sp.setBorder(new EmptyBorder(0, 4, 0, 4));
        side.add(sp, BorderLayout.CENTER);

        JLabel hint = Theme.label("<html>Double-click a user to start a<br>private message.</html>",
                Font.PLAIN, 12, Theme.MUTED);
        hint.setBorder(new EmptyBorder(8, 18, 16, 18));
        side.add(hint, BorderLayout.SOUTH);
        return side;
    }

    private JPanel buildMain() {
        JPanel main = new JPanel(new BorderLayout());
        main.setBackground(Theme.BG);
        main.add(buildConnectionBar(), BorderLayout.NORTH);

        chatPane.setEditable(false);
        chatPane.setBackground(Theme.BG);
        chatPane.setForeground(Theme.TEXT);
        chatPane.setBorder(new EmptyBorder(12, 18, 12, 18));
        ((DefaultCaret) chatPane.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        chatScroll = Theme.scroll(chatPane);
        main.add(chatScroll, BorderLayout.CENTER);
        main.add(buildInputArea(), BorderLayout.SOUTH);
        return main;
    }

    private JPanel buildConnectionBar() {
        JPanel bar = new JPanel(new GridBagLayout());
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER), new EmptyBorder(10, 16, 12, 16)));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 3, 8);
        c.anchor = GridBagConstraints.WEST;
        c.gridy = 0;
        c.gridx = 0;
        bar.add(Theme.label("Server IP", Font.PLAIN, 12, Theme.MUTED), c);
        c.gridx = 1;
        bar.add(Theme.label("Port", Font.PLAIN, 12, Theme.MUTED), c);
        c.gridx = 2;
        bar.add(Theme.label("Username", Font.PLAIN, 12, Theme.MUTED), c);

        c.gridy = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 0, 8);
        c.gridx = 0;
        c.weightx = 1.0;
        bar.add(hostField, c);
        c.gridx = 1;
        c.weightx = 0;
        bar.add(portField, c);
        c.gridx = 2;
        c.weightx = 0.6;
        bar.add(userField, c);
        c.weightx = 0;
        c.gridx = 3;
        bar.add(discoverButton, c);
        c.gridx = 4;
        bar.add(connectButton, c);
        c.gridx = 5;
        bar.add(disconnectButton, c);
        c.gridx = 6;
        c.insets = new Insets(0, 0, 0, 0);
        bar.add(reconnectButton, c);

        connectButton.addActionListener(e -> doConnect());
        disconnectButton.addActionListener(e -> client.disconnect());
        reconnectButton.addActionListener(e -> client.reconnect());
        discoverButton.addActionListener(e -> doDiscover());
        userField.addActionListener(e -> doConnect());
        hostField.addActionListener(e -> doConnect());
        return bar;
    }

    private JPanel buildInputArea() {
        JPanel area = new JPanel(new BorderLayout(0, 6));
        area.setBackground(Theme.PANEL);
        area.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER), new EmptyBorder(8, 16, 12, 16)));

        JPanel info = new JPanel(new BorderLayout(12, 0));
        info.setOpaque(false);
        info.add(tipLabel, BorderLayout.CENTER);
        info.add(bottomStatus, BorderLayout.EAST);
        area.add(info, BorderLayout.NORTH);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(inputField, BorderLayout.CENTER);
        row.add(sendButton, BorderLayout.EAST);
        area.add(row, BorderLayout.CENTER);

        inputField.addActionListener(e -> sendInput());
        sendButton.addActionListener(e -> sendInput());
        inputField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateTip();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateTip();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateTip();
            }
        });
        return area;
    }

    // ------------------------------------------------------------------ user actions

    private void doConnect() {
        if (client.getState() != ConnectionState.DISCONNECTED) {
            return;
        }
        String typed = userField.getText().trim();
        String error = client.connect(hostField.getText(), portField.getText(), typed);
        if (error != null) {
            JOptionPane.showMessageDialog(this, error, "Cannot connect", JOptionPane.WARNING_MESSAGE);
            return;
        }
        // a different user gets a clean window; callbacks are queued behind this event
        if (paneOwner != null && !paneOwner.equalsIgnoreCase(typed)) {
            chatPane.setText("");
        }
        paneOwner = typed;
    }

    private void doDiscover() {
        discoverButton.setEnabled(false);
        bottomStatus.setText("Searching the LAN for servers...");
        Thread t = new Thread(() -> {
            List<Discovery.Found> found = Discovery.scan(1500);
            SwingUtilities.invokeLater(() -> {
                discoverButton.setEnabled(client.getState() == ConnectionState.DISCONNECTED);
                bottomStatus.setText("Disconnected");
                if (found.isEmpty()) {
                    JOptionPane.showMessageDialog(this, "No server answered. Make sure the server is running and "
                            + "enter its IPv4 address manually (shown in the server window).", "Discovery",
                            JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                Discovery.Found pick = found.get(0);
                if (found.size() > 1) {
                    Object choice = JOptionPane.showInputDialog(this, "Choose a server:", "Servers found",
                            JOptionPane.PLAIN_MESSAGE, null, found.toArray(), found.get(0));
                    if (choice == null) {
                        return;
                    }
                    pick = (Discovery.Found) choice;
                }
                hostField.setText(pick.host());
                portField.setText(Integer.toString(pick.port()));
                userField.requestFocusInWindow();
            });
        }, "lanchat-discover");
        t.setDaemon(true);
        t.start();
    }

    private void startPrivateMessage(String name) {
        if (name == null || name.equalsIgnoreCase(client.getUsername()) || !inputField.isEnabled()) {
            return;
        }
        inputField.setText("/msg " + name + " ");
        inputField.requestFocusInWindow();
        inputField.setCaretPosition(inputField.getText().length());
    }

    private void sendInput() {
        String text = inputField.getText();
        if (text.trim().isEmpty()) {
            return;
        }
        client.submitInput(text);
        Matcher m = PM_PREFIX.matcher(text.trim() + " ");
        // stay in the private conversation after sending a private message
        inputField.setText(m.find() && client.getState() == ConnectionState.CONNECTED
                ? "/msg " + m.group(1) + " " : "");
        inputField.requestFocusInWindow();
    }

    private void updateTip() {
        Matcher m = PM_PREFIX.matcher(inputField.getText());
        if (m.find()) {
            tipLabel.setText("Private message to " + m.group(1) + " - only " + m.group(1) + " will see it.");
            tipLabel.setForeground(Theme.PRIVATE);
        } else {
            tipLabel.setText(DEFAULT_TIP);
            tipLabel.setForeground(Theme.MUTED);
        }
    }

    // ------------------------------------------------------------------ state

    private void applyState(ConnectionState s, String detail) {
        boolean disconnected = s == ConnectionState.DISCONNECTED;
        connectButton.setEnabled(disconnected);
        discoverButton.setEnabled(disconnected);
        disconnectButton.setEnabled(!disconnected);
        reconnectButton.setEnabled(client.hasPreviousSession() && s != ConnectionState.CONNECTING);
        hostField.setEnabled(disconnected);
        portField.setEnabled(disconnected);
        userField.setEnabled(disconnected);
        boolean connected = s == ConnectionState.CONNECTED;
        inputField.setEnabled(connected);
        sendButton.setEnabled(connected);
        Color color = switch (s) {
            case CONNECTED -> Theme.SUCCESS;
            case CONNECTING, RECONNECTING -> Theme.WARNING;
            case DISCONNECTED -> Theme.DANGER;
        };
        sidebarDot.setColor(color);
        sidebarStatus.setText(s.name());
        sidebarStatus.setForeground(color);
        bottomStatus.setText(detail);
        bottomStatus.setForeground(connected ? Theme.SUCCESS : Theme.MUTED);
        String me = client.getUsername();
        sidebarUser.setText(connected && me != null ? me : "-");
        setTitle(connected && me != null ? "LAN Chat - " + me : "LAN Chat");
        if (!connected) {
            userModel.clear();
            onlineCount.setText("0");
        }
        if (connected) {
            inputField.requestFocusInWindow();
        }
    }

    // ------------------------------------------------------------------ ChatClientListener (any thread)

    @Override
    public void onStateChanged(ConnectionState state, String detail) {
        SwingUtilities.invokeLater(() -> applyState(state, detail));
    }

    @Override
    public void onMessage(ChatMessage message) {
        SwingUtilities.invokeLater(() -> appendMessage(message));
    }

    @Override
    public void onUserList(List<String> users) {
        SwingUtilities.invokeLater(() -> {
            userModel.clear();
            users.forEach(userModel::addElement);
            onlineCount.setText(Integer.toString(users.size()));
            userList.repaint();
        });
    }

    @Override
    public void onHistoryLoaded(List<ChatMessage> history) {
        if (history.isEmpty()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            appendNote("---- Chat history (" + history.size() + " messages) ----");
            history.forEach(this::appendMessage);
            appendNote("---- End of history ----");
        });
    }

    @Override
    public void onConnectFailed(String reason) {
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, reason, "Connection failed",
                JOptionPane.ERROR_MESSAGE));
    }

    // ------------------------------------------------------------------ rendering (EDT only)

    private static SimpleAttributeSet style(Color color, boolean bold, boolean italic, int size) {
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setForeground(a, color);
        StyleConstants.setBold(a, bold);
        StyleConstants.setItalic(a, italic);
        StyleConstants.setFontFamily(a, Font.SANS_SERIF);
        StyleConstants.setFontSize(a, size);
        return a;
    }

    private static Color nameColor(String name) {
        return NAME_COLORS[Math.floorMod(name.toLowerCase(Locale.ROOT).hashCode(), NAME_COLORS.length)];
    }

    private boolean nearBottom() {
        JScrollBar bar = chatScroll.getVerticalScrollBar();
        return bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 60;
    }

    private void appendNote(String text) {
        write(text, style(Theme.MUTED, false, true, 12), StyleConstants.ALIGN_CENTER, 0, 0);
    }

    private void appendMessage(ChatMessage m) {
        String me = client.getUsername();
        String time = "[" + DateTimeUtils.formatTime(m.timestamp()) + "] ";
        SimpleAttributeSet muted = style(Theme.MUTED, false, false, 12);
        switch (m.kind()) {
            case SYSTEM -> write("[SYSTEM] " + m.text(), style(Theme.WARNING, false, true, 13),
                    StyleConstants.ALIGN_CENTER, 0, 0);
            case CHAT -> {
                boolean mine = me != null && m.sender().equalsIgnoreCase(me);
                write(new String[]{time, m.sender(), ": ", m.text()},
                        new SimpleAttributeSet[]{muted,
                                style(mine ? Theme.ACCENT : nameColor(m.sender()), true, false, 13),
                                style(Theme.MUTED, false, false, 13),
                                style(mine ? Theme.ACCENT_SOFT : Theme.TEXT, false, false, 14)},
                        mine ? StyleConstants.ALIGN_RIGHT : StyleConstants.ALIGN_LEFT,
                        mine ? 110 : 0, mine ? 0 : 110);
            }
            case PRIVATE -> {
                boolean mine = me != null && m.sender().equalsIgnoreCase(me);
                String who = mine ? "you -> " + m.recipient() : m.sender() + " -> you";
                write(new String[]{time, "[PRIVATE] " + who, ": ", m.text()},
                        new SimpleAttributeSet[]{muted, style(Theme.PRIVATE, true, false, 13),
                                style(Theme.MUTED, false, false, 13), style(Theme.PRIVATE, false, true, 14)},
                        mine ? StyleConstants.ALIGN_RIGHT : StyleConstants.ALIGN_LEFT,
                        mine ? 110 : 0, mine ? 0 : 110);
            }
        }
    }

    private void write(String text, SimpleAttributeSet attrs, int align, int leftIndent, int rightIndent) {
        write(new String[]{text}, new SimpleAttributeSet[]{attrs}, align, leftIndent, rightIndent);
    }

    private void write(String[] parts, SimpleAttributeSet[] styles, int align, int leftIndent, int rightIndent) {
        boolean stick = nearBottom();
        SimpleAttributeSet para = new SimpleAttributeSet();
        StyleConstants.setAlignment(para, align);
        StyleConstants.setLeftIndent(para, leftIndent);
        StyleConstants.setRightIndent(para, rightIndent);
        StyleConstants.setSpaceBelow(para, 6f);
        try {
            int start = doc.getLength();
            for (int i = 0; i < parts.length; i++) {
                doc.insertString(doc.getLength(), parts[i], styles[i]);
            }
            doc.insertString(doc.getLength(), "\n", styles[0]);
            doc.setParagraphAttributes(start, 1, para, false);
            if (doc.getLength() > MAX_DOC_CHARS) {
                doc.remove(0, MAX_DOC_CHARS / 4);
            }
        } catch (BadLocationException ignored) {
            // cannot happen: offsets come from the document itself
        }
        if (stick) {
            chatPane.setCaretPosition(doc.getLength());
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            new ChatGUI().setVisible(true);
        });
    }
}
