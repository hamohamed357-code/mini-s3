import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;

/**
 * Swing desktop client for Mini S3 (a JPanel, shown inside a JFrame by main).
 *
 *   java Gui                  -> starts the built-in server on port 8080 if none is running, then opens the window
 *   java Gui http://host:port -> connects to an existing server
 */
public class Gui extends JPanel {
    private static final long serialVersionUID = 1L;

    private static final String DEFAULT_URL = "http://localhost:8080";
    private static final String LOGIN_CARD = "login";
    private static final String MAIN_CARD = "main";

    private static class ReadOnlyModel extends DefaultTableModel {
        private static final long serialVersionUID = 1L;

        ReadOnlyModel(String... columns) {
            super(columns, 0);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    }

    private S3Client client;
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private final JLabel statusLabel = new JLabel(" ");
    private final JProgressBar busyBar = new JProgressBar();
    private int pending = 0;

    // login screen
    private final JTextField urlField;
    private final JTextField userField = new JTextField(22);
    private final JPasswordField passField = new JPasswordField(22);

    // main screen
    private final JLabel userLabel = new JLabel(" ");
    private final ReadOnlyModel bucketModel = new ReadOnlyModel("Bucket", "Access", "Created (UTC)");
    private final JTable bucketTable = new JTable(bucketModel);
    private final ReadOnlyModel objectModel =
            new ReadOnlyModel("Key", "Filename", "Size", "Type", "Uploaded (UTC)", "Access");
    private final JTable objectTable = new JTable(objectModel);
    private final JLabel objectsTitle = new JLabel("Objects");
    private List<Map<String, Object>> buckets = new ArrayList<>();
    private List<Map<String, Object>> objects = new ArrayList<>();
    private String currentBucket;
    private boolean updatingBucketTable = false;

    public Gui(String serverUrl, String startupNote) {
        super(new BorderLayout());
        urlField = new JTextField(serverUrl, 22);

        root.add(buildLoginPanel(), LOGIN_CARD);
        root.add(buildMainPanel(), MAIN_CARD);

        busyBar.setIndeterminate(true);
        busyBar.setVisible(false);
        busyBar.setPreferredSize(new Dimension(110, 12));
        JPanel statusBar = new JPanel(new BorderLayout(8, 0));
        statusBar.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        statusBar.add(statusLabel, BorderLayout.CENTER);
        statusBar.add(busyBar, BorderLayout.EAST);

        add(root, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);

        cards.show(root, LOGIN_CARD);
        setStatus(startupNote == null ? "Please log in or create an account." : startupNote);
    }

    // ================================================================== login

    private JPanel buildLoginPanel() {
        JPanel outer = new JPanel(new GridBagLayout());
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Sign in"),
                BorderFactory.createEmptyBorder(10, 16, 14, 16)));

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 5, 5, 5);
        c.anchor = GridBagConstraints.WEST;

        JLabel title = new JLabel("Mini S3");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 26f));
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.CENTER;
        form.add(title, c);

        c.gridwidth = 1;
        c.anchor = GridBagConstraints.WEST;
        addRow(form, c, 1, "Server:", urlField);
        addRow(form, c, 2, "Username:", userField);
        addRow(form, c, 3, "Password:", passField);

        JButton loginBtn = new JButton("Log in");
        JButton registerBtn = new JButton("Create account");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(registerBtn);
        buttons.add(loginBtn);
        c.gridx = 0;
        c.gridy = 4;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.EAST;
        form.add(buttons, c);

        loginBtn.addActionListener(e -> doLogin(false));
        registerBtn.addActionListener(e -> doLogin(true));
        userField.addActionListener(e -> passField.requestFocusInWindow());
        passField.addActionListener(e -> doLogin(false));

        outer.add(form);
        return outer;
    }

    private static void addRow(JPanel form, GridBagConstraints c, int row, String label, java.awt.Component field) {
        c.gridx = 0;
        c.gridy = row;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        form.add(field, c);
    }

    private void doLogin(boolean register) {
        final String user = userField.getText().trim();
        final String pass = new String(passField.getPassword());
        if (user.isEmpty() || pass.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter a username and a password.", "Missing data",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        final S3Client c = new S3Client(urlField.getText());
        runAsync(register ? "Creating account..." : "Logging in...", () -> {
            if (register) c.register(user, pass);
            c.login(user, pass);
            return c;
        }, loggedIn -> {
            client = loggedIn;
            passField.setText("");
            userLabel.setText("Signed in as  " + user + "   @   " + client.baseUrl());
            currentBucket = null;
            clearObjects();
            cards.show(root, MAIN_CARD);
            setStatus(register ? "Account created. Welcome, " + user + "!" : "Logged in.");
            refreshBuckets(null);
        });
    }

    private void logout() {
        if (client != null) client.logout();
        client = null;
        currentBucket = null;
        buckets = new ArrayList<>();
        bucketModel.setRowCount(0);
        clearObjects();
        passField.setText("");
        cards.show(root, LOGIN_CARD);
        setStatus("Logged out.");
    }

    // =================================================================== main

    private JPanel buildMainPanel() {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));

        JPanel top = new JPanel(new BorderLayout());
        userLabel.setFont(userLabel.getFont().deriveFont(Font.BOLD));
        JButton logoutBtn = new JButton("Log out");
        logoutBtn.addActionListener(e -> logout());
        top.add(userLabel, BorderLayout.WEST);
        top.add(logoutBtn, BorderLayout.EAST);
        p.add(top, BorderLayout.NORTH);

        // ---- buckets (left)
        JPanel left = new JPanel(new BorderLayout(0, 6));
        JLabel bucketsTitle = new JLabel("Buckets");
        bucketsTitle.setFont(bucketsTitle.getFont().deriveFont(Font.BOLD, 15f));
        left.add(bucketsTitle, BorderLayout.NORTH);
        configureTable(bucketTable);
        bucketTable.getColumnModel().getColumn(0).setPreferredWidth(110);
        bucketTable.getColumnModel().getColumn(1).setPreferredWidth(80);
        bucketTable.getColumnModel().getColumn(2).setPreferredWidth(120);
        left.add(new JScrollPane(bucketTable), BorderLayout.CENTER);

        JButton newBucket = new JButton("New bucket");
        JButton delBucket = new JButton("Delete");
        JButton accessBucket = new JButton("Public / Private");
        JButton openBucket = new JButton("Open by name...");
        JButton refreshBuckets = new JButton("Refresh");
        JPanel bucketButtons = new JPanel(new GridLayout(0, 2, 6, 6));
        bucketButtons.add(newBucket);
        bucketButtons.add(delBucket);
        bucketButtons.add(accessBucket);
        bucketButtons.add(refreshBuckets);
        bucketButtons.add(openBucket);
        left.add(bucketButtons, BorderLayout.SOUTH);

        newBucket.addActionListener(e -> createBucket());
        delBucket.addActionListener(e -> deleteBucket());
        accessBucket.addActionListener(e -> toggleBucketAccess());
        openBucket.addActionListener(e -> openBucketByName());
        refreshBuckets.addActionListener(e -> refreshBuckets(currentBucket));
        bucketTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || updatingBucketTable) return;
            int row = bucketTable.getSelectedRow();
            if (row >= 0 && row < buckets.size()) {
                currentBucket = String.valueOf(buckets.get(row).get("name"));
                refreshObjects();
            }
        });

        // ---- objects (right)
        JPanel right = new JPanel(new BorderLayout(0, 6));
        objectsTitle.setFont(objectsTitle.getFont().deriveFont(Font.BOLD, 15f));
        right.add(objectsTitle, BorderLayout.NORTH);
        configureTable(objectTable);
        objectTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        objectTable.getColumnModel().getColumn(5).setPreferredWidth(80);
        right.add(new JScrollPane(objectTable), BorderLayout.CENTER);

        JButton upload = new JButton("Upload...");
        JButton download = new JButton("Download...");
        JButton delObject = new JButton("Delete");
        JButton accessObject = new JButton("Public / Private");
        JButton details = new JButton("Details");
        JButton copyUrl = new JButton("Copy URL");
        JButton refreshObjects = new JButton("Refresh");
        JPanel objectButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        objectButtons.add(upload);
        objectButtons.add(download);
        objectButtons.add(delObject);
        objectButtons.add(accessObject);
        objectButtons.add(details);
        objectButtons.add(copyUrl);
        objectButtons.add(refreshObjects);
        right.add(objectButtons, BorderLayout.SOUTH);

        upload.addActionListener(e -> uploadFiles());
        download.addActionListener(e -> downloadSelected());
        delObject.addActionListener(e -> deleteSelectedObject());
        accessObject.addActionListener(e -> toggleObjectAccess());
        details.addActionListener(e -> showDetails());
        copyUrl.addActionListener(e -> copyUrl());
        refreshObjects.addActionListener(e -> refreshObjects());
        objectTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && objectTable.getSelectedRow() >= 0) downloadSelected();
            }
        });

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.3);
        split.setDividerLocation(340);
        split.setBorder(null);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    private static void configureTable(JTable t) {
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.setRowHeight(24);
        t.getTableHeader().setReorderingAllowed(false);
        t.setFillsViewportHeight(true);
    }

    // ============================================================== buckets

    private void refreshBuckets(String reselect) {
        if (client == null) return;
        final S3Client c = client;
        runAsync("Loading buckets...", c::listBuckets, list -> {
            buckets = list;
            updatingBucketTable = true;
            try {
                bucketModel.setRowCount(0);
                int selectRow = -1;
                for (int i = 0; i < list.size(); i++) {
                    Map<String, Object> b = list.get(i);
                    bucketModel.addRow(new Object[]{str(b.get("name")), str(b.get("acl")), shortDate(b.get("createdAt")).substring(0, 16)});
                    if (reselect != null && reselect.equals(str(b.get("name")))) selectRow = i;
                }
                if (selectRow >= 0) bucketTable.setRowSelectionInterval(selectRow, selectRow);
            } finally {
                updatingBucketTable = false;
            }
            setStatus(list.size() + " bucket(s)");
            if (reselect != null) {
                currentBucket = reselect;
                refreshObjects();
            }
        });
    }

    private void createBucket() {
        JTextField name = new JTextField(22);
        JComboBox<String> acl = new JComboBox<>(new String[]{"private", "public-read"});
        JPanel panel = new JPanel(new GridLayout(0, 1, 4, 4));
        panel.add(new JLabel("Bucket name (3-63 chars: a-z, 0-9 and '-'):"));
        panel.add(name);
        panel.add(new JLabel("Access:"));
        panel.add(acl);
        int r = JOptionPane.showConfirmDialog(this, panel, "New bucket", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return;
        final String bucketName = name.getText().trim();
        final String access = String.valueOf(acl.getSelectedItem());
        final S3Client c = client;
        runAsync("Creating bucket...", () -> {
            c.createBucket(bucketName, access);
            return bucketName;
        }, created -> {
            currentBucket = created;
            setStatus("Bucket '" + created + "' created.");
            refreshBuckets(created);
        });
    }

    private String selectedBucket() {
        int row = bucketTable.getSelectedRow();
        if (row < 0 || row >= buckets.size()) {
            JOptionPane.showMessageDialog(this, "Select a bucket first.", "No bucket selected",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        return str(buckets.get(row).get("name"));
    }

    private void deleteBucket() {
        final String name = selectedBucket();
        if (name == null) return;
        int ok = JOptionPane.showConfirmDialog(this,
                "Delete bucket '" + name + "'?\n(The server only deletes empty buckets.)",
                "Delete bucket", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ok != JOptionPane.OK_OPTION) return;
        final S3Client c = client;
        runAsync("Deleting bucket...", () -> {
            c.deleteBucket(name);
            return name;
        }, deleted -> {
            if (deleted.equals(currentBucket)) {
                currentBucket = null;
                clearObjects();
            }
            setStatus("Bucket '" + deleted + "' deleted.");
            refreshBuckets(null);
        });
    }

    private void toggleBucketAccess() {
        int row = bucketTable.getSelectedRow();
        final String name = selectedBucket();
        if (name == null) return;
        final String next = "public-read".equals(str(buckets.get(row).get("acl"))) ? "private" : "public-read";
        final S3Client c = client;
        runAsync("Updating access...", () -> {
            c.setBucketAcl(name, next);
            return name;
        }, changed -> {
            setStatus("Bucket '" + changed + "' is now " + next + ".");
            refreshBuckets(changed);
        });
    }

    private void openBucketByName() {
        String name = JOptionPane.showInputDialog(this,
                "Bucket name (for example a public-read bucket that belongs to someone else):",
                "Open bucket", JOptionPane.QUESTION_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        currentBucket = name.trim();
        updatingBucketTable = true;
        bucketTable.clearSelection();
        updatingBucketTable = false;
        refreshObjects();
    }

    // ============================================================== objects

    private void clearObjects() {
        objects = new ArrayList<>();
        objectModel.setRowCount(0);
        objectsTitle.setText("Objects");
    }

    private void refreshObjects() {
        if (client == null) return;
        if (currentBucket == null) {
            clearObjects();
            return;
        }
        final String bucket = currentBucket;
        final S3Client c = client;
        objectsTitle.setText("Objects in '" + bucket + "'");
        runAsync("Loading objects...", () -> c.listObjects(bucket), list -> {
            if (!bucket.equals(currentBucket)) return; // user already switched to another bucket
            objects = list;
            objectModel.setRowCount(0);
            for (Map<String, Object> o : list) {
                objectModel.addRow(new Object[]{
                        str(o.get("key")), str(o.get("filename")), humanSize(o.get("size")),
                        str(o.get("contentType")), shortDate(o.get("uploadDate")), str(o.get("acl"))});
            }
            setStatus(list.size() + " object(s) in '" + bucket + "'");
        });
    }

    private boolean requireBucket() {
        if (currentBucket == null) {
            JOptionPane.showMessageDialog(this, "Select a bucket first.", "No bucket selected",
                    JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        return true;
    }

    private Map<String, Object> selectedObject() {
        if (!requireBucket()) return null;
        int row = objectTable.getSelectedRow();
        if (row < 0 || row >= objects.size()) {
            JOptionPane.showMessageDialog(this, "Select an object first.", "No object selected",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        return objects.get(row);
    }

    private void uploadFiles() {
        if (!requireBucket()) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Choose file(s) to upload");
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File[] chosen = chooser.getSelectedFiles();
        if (chosen == null || chosen.length == 0) return;

        Object[] options = {"Private", "Public read", "Cancel"};
        int choice = JOptionPane.showOptionDialog(this, "Who can download the uploaded file(s)?", "Access",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice != 0 && choice != 1) return;
        final String acl = choice == 1 ? "public-read" : "private";

        Set<String> existing = new HashSet<>();
        for (Map<String, Object> o : objects) existing.add(str(o.get("key")));
        final List<File> toUpload = new ArrayList<>();
        for (File f : chosen) {
            if (existing.contains(f.getName())) {
                int ok = JOptionPane.showConfirmDialog(this,
                        "An object named '" + f.getName() + "' already exists.\nReplace it?",
                        "Replace object", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                if (ok != JOptionPane.YES_OPTION) continue;
            }
            toUpload.add(f);
        }
        if (toUpload.isEmpty()) return;

        final String bucket = currentBucket;
        final S3Client c = client;
        runAsync("Uploading...", () -> {
            List<String> failures = new ArrayList<>();
            for (File f : toUpload) {
                try {
                    c.upload(bucket, f.getName(), f.toPath(), acl);
                } catch (ApiException e) {
                    failures.add(f.getName() + ": " + e.getMessage());
                }
            }
            return failures;
        }, failures -> {
            int okCount = toUpload.size() - failures.size();
            setStatus(okCount + " file(s) uploaded to '" + bucket + "'");
            refreshObjects();
            if (!failures.isEmpty()) {
                JOptionPane.showMessageDialog(this, String.join("\n", failures), "Some uploads failed",
                        JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private void downloadSelected() {
        Map<String, Object> o = selectedObject();
        if (o == null) return;
        final String key = str(o.get("key"));
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save as");
        chooser.setSelectedFile(new File(str(o.get("filename"))));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        final File target = chooser.getSelectedFile();
        if (target.exists()) {
            int ok = JOptionPane.showConfirmDialog(this, target.getName() + " already exists.\nReplace it?",
                    "Replace file", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (ok != JOptionPane.YES_OPTION) return;
        }
        final String bucket = currentBucket;
        final S3Client c = client;
        runAsync("Downloading...", () -> {
            c.download(bucket, key, target.toPath());
            return target;
        }, saved -> setStatus("Saved to " + saved.getAbsolutePath()));
    }

    private void deleteSelectedObject() {
        Map<String, Object> o = selectedObject();
        if (o == null) return;
        final String key = str(o.get("key"));
        int ok = JOptionPane.showConfirmDialog(this, "Delete object '" + key + "'?", "Delete object",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ok != JOptionPane.OK_OPTION) return;
        final String bucket = currentBucket;
        final S3Client c = client;
        runAsync("Deleting object...", () -> {
            c.deleteObject(bucket, key);
            return key;
        }, deleted -> {
            setStatus("Object '" + deleted + "' deleted.");
            refreshObjects();
        });
    }

    private void toggleObjectAccess() {
        Map<String, Object> o = selectedObject();
        if (o == null) return;
        final String key = str(o.get("key"));
        final String next = "public-read".equals(str(o.get("acl"))) ? "private" : "public-read";
        final String bucket = currentBucket;
        final S3Client c = client;
        runAsync("Updating access...", () -> {
            c.setObjectAcl(bucket, key, next);
            return key;
        }, changed -> {
            setStatus("Object '" + changed + "' is now " + next + ".");
            refreshObjects();
        });
    }

    private void showDetails() {
        Map<String, Object> o = selectedObject();
        if (o == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("Bucket:        ").append(str(o.get("bucket"))).append('\n');
        sb.append("Key:           ").append(str(o.get("key"))).append('\n');
        sb.append("Object ID:     ").append(str(o.get("id"))).append('\n');
        sb.append("Filename:      ").append(str(o.get("filename"))).append('\n');
        sb.append("Size:          ").append(humanSize(o.get("size"))).append(" (").append(str(o.get("size")))
                .append(" bytes)\n");
        sb.append("Content type:  ").append(str(o.get("contentType"))).append('\n');
        sb.append("ETag (MD5):    ").append(str(o.get("etag"))).append('\n');
        sb.append("Uploaded:      ").append(str(o.get("uploadDate"))).append('\n');
        sb.append("Owner:         ").append(str(o.get("owner"))).append('\n');
        sb.append("Access:        ").append(str(o.get("acl"))).append('\n');
        sb.append("URL:           ").append(client.objectUrl(str(o.get("bucket")), str(o.get("key"))));
        JTextArea area = new JTextArea(sb.toString());
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JOptionPane.showMessageDialog(this, new JScrollPane(area), "Object details", JOptionPane.PLAIN_MESSAGE);
    }

    private void copyUrl() {
        Map<String, Object> o = selectedObject();
        if (o == null) return;
        String url = client.objectUrl(currentBucket, str(o.get("key")));
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(url), null);
        setStatus("URL copied: " + url);
    }

    // ================================================================ helpers

    private <T> void runAsync(String message, Callable<T> work, Consumer<T> onSuccess) {
        pending++;
        busyBar.setVisible(true);
        setStatus(message);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                pending--;
                if (pending <= 0) busyBar.setVisible(false);
                try {
                    onSuccess.accept(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    showError(e.getCause());
                }
            }
        }.execute();
    }

    private void showError(Throwable t) {
        String message = t.getMessage() == null ? t.toString() : t.getMessage();
        setStatus("Error: " + message);
        if (t instanceof ApiException && ((ApiException) t).status == 401 && client != null && client.isLoggedIn()) {
            JOptionPane.showMessageDialog(this, message + "\nPlease log in again.", "Session expired",
                    JOptionPane.WARNING_MESSAGE);
            logout();
            return;
        }
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String shortDate(Object iso) {
        String s = str(iso).replace('T', ' ');
        return s.length() >= 19 ? s.substring(0, 19) : s;
    }

    private static String humanSize(Object sizeObj) {
        if (!(sizeObj instanceof Number)) return "";
        long b = ((Number) sizeObj).longValue();
        if (b < 1024) return b + " B";
        double v = b / 1024.0;
        if (v < 1024) return String.format("%.1f KB", v);
        v /= 1024.0;
        if (v < 1024) return String.format("%.1f MB", v);
        return String.format("%.1f GB", v / 1024.0);
    }

    // ================================================================== main

    private static boolean isListening(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 400);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void main(String[] args) {
        String url = DEFAULT_URL;
        String note = null;
        if (args.length > 0) {
            url = args[0];
        } else if (!isListening("localhost", 8080)) {
            try {
                RestServer server = new RestServer(8080, Paths.get("data"));
                server.start();
                note = "Built-in server started on port 8080 (data folder: " + Paths.get("data").toAbsolutePath() + ")";
            } catch (Exception e) {
                note = "Could not start the built-in server: " + e.getMessage();
            }
        } else {
            note = "Connected to the server already running on port 8080.";
        }

        final String finalUrl = url;
        final String finalNote = note;
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // keep the default look and feel
            }
            JFrame frame = new JFrame("Mini S3 - Object Storage");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.add(new Gui(finalUrl, finalNote));
            frame.setSize(1100, 640);
            frame.setMinimumSize(new Dimension(900, 520));
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }
}
