package server;

import model.User;
import utils.DateTimeUtils;
import utils.NetworkUtils;
import utils.Theme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.BindException;
import java.util.List;

/**
 * Server dashboard. Start with {@code java -cp out server.ServerGUI}.
 *
 * <p>All networking runs on server threads; this class only touches Swing
 * components on the event dispatch thread.
 */
@SuppressWarnings("serial")
public final class ServerGUI extends JFrame implements ServerListener {

    private static final long serialVersionUID = 1L;
    private static final int MAX_LOG_LINES = 2000;

    private volatile ChatServer server;

    private final JTextField portField = Theme.field(6);
    private final Theme.RoundedButton startButton = Theme.button("Start Server", Theme.ACCENT);
    private final Theme.RoundedButton stopButton = Theme.button("Stop Server", Theme.DANGER);
    private final Theme.StatusDot statusDot = new Theme.StatusDot();
    private final JLabel statusLabel = Theme.label("STOPPED", Font.BOLD, 12, Theme.MUTED);
    private final DefaultListModel<NetworkUtils.LocalAddress> addressModel = new DefaultListModel<>();
    private final JList<NetworkUtils.LocalAddress> addressList = new JList<>(addressModel);
    private final JTextField connectionField = Theme.field(18);
    private final Theme.RoundedButton copyButton = Theme.button("Copy", Theme.NEUTRAL_BUTTON);
    private final JLabel onlineValue = Theme.label("0", Font.BOLD, 22, Theme.TEXT);
    private final JLabel uptimeValue = Theme.label("00:00:00", Font.BOLD, 22, Theme.TEXT);
    private final JLabel portValue = Theme.label("-", Font.BOLD, 22, Theme.TEXT);
    private final DefaultTableModel tableModel = new DefaultTableModel(
            new String[]{"Username", "Remote address", "Connected since", "Messages"}, 0) {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTextArea logArea = new JTextArea();
    private final Timer ticker = new Timer(1000, e -> tick());

    public ServerGUI() {
        super("LAN Chat Server");
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        getContentPane().setBackground(Theme.BG);
        setLayout(new BorderLayout(0, 0));
        add(buildHeader(), BorderLayout.NORTH);
        add(buildBody(), BorderLayout.CENTER);
        setMinimumSize(new Dimension(980, 640));
        setSize(1120, 720);
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdownAndExit();
            }
        });
        portField.setText(Integer.toString(ChatServer.DEFAULT_PORT));
        refreshAddresses();
        applyRunning(false);
        ticker.start();
    }

    // ------------------------------------------------------------------ layout

    private JPanel buildHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Theme.PANEL);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER), new EmptyBorder(14, 20, 14, 20)));
        JPanel title = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        title.setOpaque(false);
        title.add(new Theme.LogoBadge("LC"));
        title.add(Theme.label("LAN CHAT SERVER", Font.BOLD, 20, Theme.TEXT));
        JPanel status = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        status.setOpaque(false);
        status.add(statusDot);
        status.add(statusLabel);
        header.add(title, BorderLayout.WEST);
        header.add(status, BorderLayout.EAST);
        return header;
    }

    private JPanel buildBody() {
        JPanel body = new JPanel(new BorderLayout(14, 0));
        body.setBackground(Theme.BG);
        body.setBorder(new EmptyBorder(14, 14, 14, 14));

        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setPreferredSize(new Dimension(380, 100));
        left.add(spaced(Theme.card("SERVER CONTROL", buildControls())));
        left.add(Box.createVerticalStrut(12));
        left.add(spaced(Theme.card("CONNECTION ADDRESS", buildAddressPanel())));
        left.add(Box.createVerticalStrut(12));
        left.add(spaced(Theme.card("STATISTICS", buildStats())));
        left.add(Box.createVerticalGlue());

        JPanel right = new JPanel(new GridLayout(2, 1, 0, 12));
        right.setOpaque(false);
        right.add(Theme.card("CONNECTED USERS", buildTable()));
        right.add(Theme.card("SERVER EVENT LOG", buildLog()));

        body.add(left, BorderLayout.WEST);
        body.add(right, BorderLayout.CENTER);
        return body;
    }

    private static JPanel spaced(JPanel card) {
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
        return card;
    }

    private JPanel buildControls() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        p.setOpaque(false);
        p.add(Theme.label("Port", Font.PLAIN, 13, Theme.MUTED));
        p.add(portField);
        p.add(startButton);
        p.add(stopButton);
        startButton.addActionListener(e -> startServer());
        stopButton.addActionListener(e -> stopServer());
        portField.addActionListener(e -> startServer());
        portField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateConnectionField();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateConnectionField();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateConnectionField();
            }
        });
        return p;
    }

    private JPanel buildAddressPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);

        JTextArea help = new JTextArea("Clients on other computers must connect to one of these private LAN IPv4 "
                + "addresses (usually 192.168.x.x or 10.x.x.x). \"localhost\" or 127.0.0.1 only works on this "
                + "computer. Windows Firewall must allow inbound TCP on the server port.");
        help.setEditable(false);
        help.setFocusable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setOpaque(false);
        help.setForeground(Theme.MUTED);
        help.setFont(Theme.font(Font.PLAIN, 12));
        p.add(help, BorderLayout.NORTH);

        addressList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        addressList.setVisibleRowCount(4);
        addressList.setBackground(Theme.PANEL_ALT);
        addressList.setForeground(Theme.TEXT);
        addressList.setFont(Theme.font(Font.PLAIN, 13));
        addressList.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                NetworkUtils.LocalAddress a = (NetworkUtils.LocalAddress) value;
                setIcon(new Theme.DotIcon(a.privateLan() ? Theme.SUCCESS : Theme.MUTED));
                setBorder(new EmptyBorder(4, 8, 4, 8));
                return this;
            }
        });
        addressList.addListSelectionListener(e -> updateConnectionField());
        JScrollPane sp = Theme.scroll(addressList);
        sp.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        p.add(sp, BorderLayout.CENTER);

        connectionField.setEditable(false);
        connectionField.setFont(Theme.font(Font.BOLD, 14));
        copyButton.addActionListener(e -> copyAddress());
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(connectionField, BorderLayout.CENTER);
        row.add(copyButton, BorderLayout.EAST);
        p.add(row, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildStats() {
        JPanel p = new JPanel(new GridLayout(1, 3, 10, 0));
        p.setOpaque(false);
        p.add(stat("Online users", onlineValue));
        p.add(stat("Uptime", uptimeValue));
        p.add(stat("Listening port", portValue));
        return p;
    }

    private static JPanel stat(String caption, JLabel value) {
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(value, BorderLayout.CENTER);
        p.add(Theme.label(caption, Font.PLAIN, 12, Theme.MUTED), BorderLayout.SOUTH);
        return p;
    }

    private JScrollPane buildTable() {
        JTable table = new JTable(tableModel);
        table.setRowHeight(28);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setBackground(Theme.PANEL);
        table.setForeground(Theme.TEXT);
        table.setSelectionBackground(new Color(0x1E3A5F));
        table.setSelectionForeground(Color.WHITE);
        table.setFont(Theme.font(Font.PLAIN, 13));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setDefaultRenderer(new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, false, false, row, col);
                setBackground(Theme.PANEL_ALT);
                setForeground(Theme.MUTED);
                setFont(Theme.font(Font.BOLD, 12));
                setBorder(new EmptyBorder(6, 10, 6, 10));
                return this;
            }
        });
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, sel, false, row, col);
                setBorder(new EmptyBorder(0, 10, 0, 10));
                return this;
            }
        });
        return Theme.scroll(table);
    }

    private JScrollPane buildLog() {
        logArea.setEditable(false);
        logArea.setBackground(Theme.PANEL);
        logArea.setForeground(new Color(0xC9D1DB));
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        logArea.setBorder(new EmptyBorder(4, 4, 4, 4));
        return Theme.scroll(logArea);
    }

    // ------------------------------------------------------------------ actions

    private void refreshAddresses() {
        addressModel.clear();
        for (NetworkUtils.LocalAddress a : NetworkUtils.getLocalIPv4Addresses()) {
            addressModel.addElement(a);
        }
        if (!addressModel.isEmpty()) {
            addressList.setSelectedIndex(0);
        }
        updateConnectionField();
    }

    private void updateConnectionField() {
        NetworkUtils.LocalAddress a = addressList.getSelectedValue();
        if (a == null) {
            connectionField.setText("");
            return;
        }
        String port = portField.getText().trim();
        ChatServer s = server;
        if (s != null && s.isRunning()) {
            port = Integer.toString(s.getPort());
        }
        connectionField.setText(port.isEmpty() ? a.ip() : a.ip() + ":" + port);
    }

    private void copyAddress() {
        String text = connectionField.getText();
        if (text.isEmpty()) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        copyButton.setText("Copied!");
        Timer t = new Timer(1200, e -> copyButton.setText("Copy"));
        t.setRepeats(false);
        t.start();
    }

    private void startServer() {
        if (server != null && server.isRunning()) {
            return;
        }
        final int port;
        try {
            port = NetworkUtils.parsePort(portField.getText());
        } catch (IllegalArgumentException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "Invalid port", JOptionPane.ERROR_MESSAGE);
            return;
        }
        startButton.setEnabled(false);
        portField.setEnabled(false);
        refreshAddresses();
        Thread t = new Thread(() -> {
            ChatServer s = new ChatServer(this);
            try {
                s.start(port);
                server = s;
                SwingUtilities.invokeLater(() -> {
                    updateConnectionField();
                    applyRunning(true);
                });
            } catch (java.io.IOException | RuntimeException e) {
                String text = e instanceof BindException
                        ? "Port " + port + " is already in use. Choose another port or close the other program."
                        : "Could not start the server: " + e.getMessage();
                SwingUtilities.invokeLater(() -> {
                    applyRunning(false);
                    JOptionPane.showMessageDialog(this, text, "Server error", JOptionPane.ERROR_MESSAGE);
                });
            }
        }, "lanchat-server-start");
        t.start();
    }

    private void stopServer() {
        ChatServer s = server;
        if (s == null) {
            return;
        }
        stopButton.setEnabled(false);
        Thread t = new Thread(() -> {
            s.stop();
            SwingUtilities.invokeLater(() -> {
                server = null;
                applyRunning(false);
                refreshUsers();
            });
        }, "lanchat-server-stop");
        t.start();
    }

    private void shutdownAndExit() {
        setVisible(false);
        ticker.stop();
        ChatServer s = server;
        Thread t = new Thread(() -> {
            if (s != null) {
                s.stop();
            }
            System.exit(0);
        }, "lanchat-server-exit");
        t.start();
    }

    // ------------------------------------------------------------------ view updates (EDT only)

    private void applyRunning(boolean running) {
        startButton.setEnabled(!running);
        stopButton.setEnabled(running);
        portField.setEnabled(!running);
        statusDot.setColor(running ? Theme.SUCCESS : Theme.DANGER);
        statusLabel.setText(running ? "RUNNING" : "STOPPED");
        statusLabel.setForeground(running ? Theme.SUCCESS : Theme.MUTED);
        ChatServer s = server;
        portValue.setText(running && s != null ? Integer.toString(s.getPort()) : "-");
        tick();
    }

    private void tick() {
        ChatServer s = server;
        uptimeValue.setText(DateTimeUtils.formatUptime(s != null ? s.getUptimeMillis() : 0));
        refreshUsers();
    }

    private void refreshUsers() {
        ChatServer s = server;
        List<User> users = s != null && s.isRunning() ? s.snapshotUsers() : List.of();
        onlineValue.setText(Integer.toString(users.size()));
        // keep the table up to date without discarding the selection while nothing changed
        boolean same = tableModel.getRowCount() == users.size();
        for (int i = 0; same && i < users.size(); i++) {
            User u = users.get(i);
            same = tableModel.getValueAt(i, 0).equals(u.username())
                    && tableModel.getValueAt(i, 1).equals(u.remoteAddress())
                    && tableModel.getValueAt(i, 3).equals(u.messagesSent());
        }
        if (same) {
            return;
        }
        tableModel.setRowCount(0);
        for (User u : users) {
            tableModel.addRow(new Object[]{u.username(), u.remoteAddress(),
                    DateTimeUtils.formatStamp(u.connectedAt()), u.messagesSent()});
        }
    }

    // ------------------------------------------------------------------ ServerListener (any thread)

    @Override
    public void onLog(String line) {
        SwingUtilities.invokeLater(() -> {
            logArea.append(line + "\n");
            if (logArea.getLineCount() > MAX_LOG_LINES) {
                try {
                    logArea.replaceRange("", 0, logArea.getLineEndOffset(MAX_LOG_LINES / 4));
                } catch (javax.swing.text.BadLocationException ignored) {
                    // keep everything
                }
            }
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    @Override
    public void onUsersChanged() {
        SwingUtilities.invokeLater(this::refreshUsers);
    }

    @Override
    public void onRunningChanged(boolean running) {
        // start/stop completion is applied by startServer()/stopServer(); nothing extra needed here
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            new ServerGUI().setVisible(true);
        });
    }
}
