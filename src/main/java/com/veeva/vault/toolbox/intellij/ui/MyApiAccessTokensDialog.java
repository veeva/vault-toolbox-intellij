package com.veeva.vault.toolbox.intellij.ui;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokenRecord;
import com.veeva.vault.toolbox.core.auth.ApiAccessTokens;
import com.veeva.vault.toolbox.intellij.credentials.ApiAccessTokenSession;
import com.veeva.vault.toolbox.intellij.credentials.UserApiAccessTokens;
import com.veeva.vault.toolbox.intellij.project.ToolboxProject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Lists the signed-in user's API access tokens on the connected Vault, with their status, expiration date and
 * last use, and lets the user delete tokens or generate a new one. Token values are never shown, because Vault
 * returns them only when a token is created.
 */
public class MyApiAccessTokensDialog extends DialogWrapper {

    private final ToolboxProject toolboxProject;
    private final String vaultDns;
    private final TokenTableModel tableModel = new TokenTableModel();
    private final JBTable tokenTable = new JBTable(tableModel);
    private final JBLabel summaryLabel = new JBLabel("Loading tokens");
    private final JButton deleteButton = new JButton("Delete", AllIcons.General.Remove);
    private final JButton generateButton = new JButton("Generate New Token", AllIcons.General.Add);
    private final JButton refreshButton = new JButton("Refresh", AllIcons.Actions.Refresh);

    /**
     * Creates the dialog and starts loading the tokens.
     *
     * @param toolboxProject the project whose connection is used
     */
    public MyApiAccessTokensDialog(ToolboxProject toolboxProject) {
        super(toolboxProject.getProject(), true);
        this.toolboxProject = toolboxProject;
        this.vaultDns = toolboxProject.getVaultDNS();
        setTitle("My API Access Tokens — " + vaultDns);
        setOKButtonText("Close");
        init();
        reload();
    }

    /**
     * Builds the summary line, the token table and the action buttons.
     *
     * @return the content panel
     */
    @Override
    protected @Nullable JComponent createCenterPanel() {
        tokenTable.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        tokenTable.getEmptyText().setText("No API access tokens");
        tokenTable.setDefaultRenderer(Object.class, new TokenCellRenderer());
        tokenTable.getColumnModel().getColumn(TokenTableModel.NAME_COLUMN).setPreferredWidth(JBUI.scale(260));
        tokenTable.getColumnModel().getColumn(TokenTableModel.STATUS_COLUMN).setPreferredWidth(JBUI.scale(80));
        tokenTable.getColumnModel().getColumn(TokenTableModel.EXPIRES_COLUMN).setPreferredWidth(JBUI.scale(190));
        tokenTable.getColumnModel().getColumn(TokenTableModel.LAST_USED_COLUMN).setPreferredWidth(JBUI.scale(110));
        tokenTable.getSelectionModel().addListSelectionListener(event -> deleteButton.setEnabled(tokenTable.getSelectedRowCount() > 0));
        deleteButton.setEnabled(false);
        deleteButton.addActionListener(event -> deleteSelectedTokens());
        generateButton.addActionListener(event -> generateToken());
        refreshButton.addActionListener(event -> reload());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(generateButton);
        buttons.add(deleteButton);
        buttons.add(refreshButton);

        JBScrollPane scrollPane = new JBScrollPane(tokenTable);
        scrollPane.setPreferredSize(new Dimension(JBUI.scale(680), JBUI.scale(260)));

        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(summaryLabel, BorderLayout.NORTH);
        summaryLabel.setIconTextGap(JBUI.scale(6));
        panel.add(scrollPane, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    /**
     * Generates a new token, asking first when the listed tokens already reach Vault's limit, then reloads the list.
     */
    private void generateToken() {
        if (tableModel.getRowCount() >= UserApiAccessTokens.TOKEN_LIMIT) {
            int choice = Messages.showOkCancelDialog(getContentPanel(),
                    "You have " + tableModel.getRowCount() + " tokens, and Vault allows " + UserApiAccessTokens.TOKEN_LIMIT
                            + " per user. Vault may refuse to create another one until you delete some.",
                    "API Access Token Limit", "Generate Anyway", Messages.getCancelButton(), Messages.getWarningIcon());
            if (choice != Messages.OK) {
                return;
            }
        }
        ApiAccessTokenRenewal.startRenewal(toolboxProject, false);
        reload();
    }

    /**
     * Reloads the tokens from Vault on a pooled thread and refreshes the table when they arrive.
     */
    private void reload() {
        summaryLabel.setText("Loading tokens");
        summaryLabel.setIcon(null);
        refreshButton.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            UserApiAccessTokens.ListResult result = UserApiAccessTokens.list(toolboxProject);
            ApplicationManager.getApplication().invokeLater(() -> showTokens(result), ModalityState.any());
        });
    }

    /**
     * Shows a listing result in the table and the summary line.
     *
     * @param result the tokens, or why they could not be read
     */
    private void showTokens(UserApiAccessTokens.ListResult result) {
        refreshButton.setEnabled(true);
        if (!result.isSuccessful()) {
            tableModel.setTokens(List.of(), null);
            summaryLabel.setIcon(AllIcons.General.Error);
            summaryLabel.setText(WrappedHtml.of("Could not read your tokens: " + escapeHtml(result.getErrorMessage()), 620));
            return;
        }
        List<ApiAccessTokenRecord> tokens = result.getTokens();
        tableModel.setTokens(tokens, findCurrentTokenId(tokens));
        LocalDate today = LocalDate.now();
        long usableCount = tokens.stream().filter(token -> token.isUsable(today)).count();
        String summary = tokens.size() + " token" + (tokens.size() == 1 ? "" : "s") + ", " + usableCount + " usable."
                + " Vault allows " + UserApiAccessTokens.TOKEN_LIMIT + " per user, including inactive ones.";
        if (tokens.size() >= UserApiAccessTokens.TOKEN_LIMIT) {
            summaryLabel.setIcon(AllIcons.General.Warning);
            summary += " Delete expired or unused tokens to create more.";
        } else {
            summaryLabel.setIcon(null);
        }
        summaryLabel.setText(WrappedHtml.of(summary, 620));
    }

    /**
     * Finds the token behind the current connection by its name and expiration date.
     *
     * @param tokens the user's tokens
     * @return the token's record ID, or {@code null} when the connection does not use a token or it cannot be
     *         identified with certainty
     */
    private String findCurrentTokenId(List<ApiAccessTokenRecord> tokens) {
        ApiAccessTokenSession tokenSession = toolboxProject.getApiAccessTokenSession();
        if (tokenSession == null) {
            return null;
        }
        return ApiAccessTokenRecord.findUniqueActiveToken(tokens, null, tokenSession.getTokenName(),
                tokenSession.getExpirationDate()).map(ApiAccessTokenRecord::getId).orElse(null);
    }

    /**
     * Asks for confirmation and deletes the selected tokens. Deleting the token behind the current connection
     * signs the project out, which the confirmation states.
     */
    private void deleteSelectedTokens() {
        List<ApiAccessTokenRecord> selected = new ArrayList<>();
        for (int viewRow : tokenTable.getSelectedRows()) {
            selected.add(tableModel.getToken(tokenTable.convertRowIndexToModel(viewRow)));
        }
        if (selected.isEmpty()) {
            return;
        }
        boolean includesCurrentToken = selected.stream().anyMatch(token -> token.getId().equals(tableModel.currentTokenId));
        StringBuilder message = new StringBuilder("Delete ");
        message.append(selected.size() == 1 ? "the token \"" + selected.get(0).getName() + "\"" : selected.size() + " tokens");
        message.append(" on ").append(vaultDns).append("?\n\nAnything still using ")
                .append(selected.size() == 1 ? "it" : "them").append(" stops working immediately. This cannot be undone.");
        if (includesCurrentToken) {
            message.append("\n\nVault Toolbox is signed in with one of these tokens and will be signed out.");
        }
        int choice = Messages.showOkCancelDialog(getContentPanel(), message.toString(), "Delete API Access Tokens",
                "Delete", Messages.getCancelButton(), Messages.getWarningIcon());
        if (choice != Messages.OK) {
            return;
        }
        List<String> tokenIds = selected.stream().map(ApiAccessTokenRecord::getId).toList();
        deleteButton.setEnabled(false);
        summaryLabel.setText("Deleting");
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String failure = UserApiAccessTokens.delete(toolboxProject, tokenIds);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (failure != null) {
                    Messages.showErrorDialog(getContentPanel(), "Some tokens were not deleted:\n" + failure, "Delete API Access Tokens");
                }
                if (includesCurrentToken && failure == null) {
                    close(OK_EXIT_CODE);
                    toolboxProject.disconnect();
                    return;
                }
                reload();
            }, ModalityState.any());
        });
    }

    /**
     * Shows only the Close button.
     *
     * @return the dialog actions
     */
    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getOKAction()};
    }

    /**
     * Escapes text for display inside HTML.
     *
     * @param text the text to escape
     * @return the escaped text
     */
    private static String escapeHtml(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Read-only table of tokens: name, status, expiration and last use.
     */
    private static final class TokenTableModel extends AbstractTableModel {
        /** Column showing the token's name. */
        static final int NAME_COLUMN = 0;
        /** Column showing whether the token is active. */
        static final int STATUS_COLUMN = 1;
        /** Column showing the expiration date and time left. */
        static final int EXPIRES_COLUMN = 2;
        /** Column showing when the token was last used. */
        static final int LAST_USED_COLUMN = 3;
        private static final String[] COLUMN_NAMES = {"Name", "Status", "Expires", "Last Used"};

        private List<ApiAccessTokenRecord> tokens = List.of();
        private String currentTokenId;

        /**
         * Replaces the rows.
         *
         * @param newTokens      the tokens to show
         * @param newCurrentId   the record ID of the token behind the current connection, or {@code null}
         */
        void setTokens(List<ApiAccessTokenRecord> newTokens, String newCurrentId) {
            this.tokens = newTokens;
            this.currentTokenId = newCurrentId;
            fireTableDataChanged();
        }

        /**
         * Gets the token shown in a model row.
         *
         * @param modelRow the model row index
         * @return the token
         */
        ApiAccessTokenRecord getToken(int modelRow) {
            return tokens.get(modelRow);
        }

        /**
         * @return the number of tokens
         */
        @Override
        public int getRowCount() {
            return tokens.size();
        }

        /**
         * @return the number of columns
         */
        @Override
        public int getColumnCount() {
            return COLUMN_NAMES.length;
        }

        /**
         * Gets a column's header.
         *
         * @param column the column index
         * @return the header text
         */
        @Override
        public String getColumnName(int column) {
            return COLUMN_NAMES[column];
        }

        /**
         * Gets the text shown in a cell.
         *
         * @param rowIndex    the model row index
         * @param columnIndex the column index
         * @return the cell text
         */
        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            ApiAccessTokenRecord token = tokens.get(rowIndex);
            LocalDate today = LocalDate.now();
            switch (columnIndex) {
                case NAME_COLUMN:
                    return token.getId().equals(currentTokenId) ? token.getName() + "  (this connection)" : token.getName();
                case STATUS_COLUMN:
                    if (!token.isActive()) {
                        return "Inactive";
                    }
                    return ApiAccessTokens.isExpired(token.getExpirationDate(), today) ? "Expired" : "Active";
                case EXPIRES_COLUMN:
                    return token.getExpirationDate() == null ? "Never"
                            : token.getExpirationDate() + " (" + ApiAccessTokens.describeRemainingTime(token.getExpirationDate(), today) + ")";
                case LAST_USED_COLUMN:
                    return token.getLastUsedDate() == null ? "Never" : token.getLastUsedDate().toString();
                default:
                    return "";
            }
        }
    }

    /**
     * Greys out inactive tokens and colors expiration dates orange inside the renewal window and red once passed.
     */
    private static final class TokenCellRenderer extends DefaultTableCellRenderer {

        /**
         * Configures the renderer for one cell.
         *
         * @param table      the table
         * @param value      the cell text
         * @param isSelected whether the row is selected
         * @param hasFocus   whether the cell has focus
         * @param row        the view row index
         * @param column     the column index
         * @return this renderer
         */
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (isSelected) {
                return this;
            }
            TokenTableModel model = (TokenTableModel) table.getModel();
            ApiAccessTokenRecord token = model.getToken(table.convertRowIndexToModel(row));
            LocalDate today = LocalDate.now();
            Color foreground = table.getForeground();
            if (!token.isActive()) {
                foreground = JBColor.GRAY;
            } else if (column == TokenTableModel.STATUS_COLUMN && ApiAccessTokens.isExpired(token.getExpirationDate(), today)) {
                foreground = JBColor.RED;
            } else if (column == TokenTableModel.EXPIRES_COLUMN && ApiAccessTokens.isExpired(token.getExpirationDate(), today)) {
                foreground = JBColor.RED;
            } else if (column == TokenTableModel.EXPIRES_COLUMN && ApiAccessTokens.isRenewalDue(token.getExpirationDate(), today)) {
                foreground = JBColor.ORANGE;
            }
            setForeground(foreground);
            return this;
        }
    }
}
