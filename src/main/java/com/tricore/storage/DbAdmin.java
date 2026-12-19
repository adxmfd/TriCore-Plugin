package com.tricore.storage;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Backend-agnostic, read/write table browser used by the web dashboard's Database tab. All schema discovery
 * goes through JDBC {@link DatabaseMetaData} (so it works on both the SQLite and MySQL backends), and every
 * statement is built with <b>validated identifiers</b> (table/column names are checked against the live schema
 * and quoted with the driver's own quote string — never interpolated from raw input) and <b>parameterised
 * values</b> ({@code ?}). This is an admin-only surface reachable only behind the dashboard's authenticated,
 * CSRF-guarded API; even so it refuses UPDATE/DELETE without a WHERE and never accepts a table or column that
 * is not in the schema.
 *
 * <p>Callers pass the backend {@link Connection} (each {@link Storage} impl supplies its own under the same
 * lock/pool it uses for everything else, so there is a single writer and normal locking applies).
 */
public final class DbAdmin {

    private DbAdmin() {
    }

    /** Thrown for any admin-DB failure (bad table/column, SQL error); carries a human-readable message. */
    public static final class DbAdminException extends RuntimeException {
        public DbAdminException(String message) {
            super(message);
        }
        public DbAdminException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A column's name, SQL type name, and whether it is part of the primary key. */
    public record Column(String name, String type, boolean pk) {}

    /** One page of a table: its columns, the rows (each an ordered column→string map, nulls preserved), total. */
    public record Page(List<Column> columns, List<Map<String, String>> rows, long total) {}

    // ------------------------------------------------------------------ introspection

    /** User table names (system tables like {@code sqlite_*} excluded), case-insensitive sorted. */
    public static List<String> tables(Connection c) {
        try {
            List<String> out = new ArrayList<>();
            DatabaseMetaData md = c.getMetaData();
            try (ResultSet rs = md.getTables(c.getCatalog(), null, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_NAME");
                    if (name == null) continue;
                    if (name.toLowerCase(Locale.ROOT).startsWith("sqlite_")) continue;
                    out.add(name);
                }
            }
            out.sort(String.CASE_INSENSITIVE_ORDER);
            return out;
        } catch (SQLException e) {
            throw new DbAdminException("Could not list tables: " + e.getMessage(), e);
        }
    }

    /** Columns of {@code table} (in ordinal order), each flagged if it is part of the primary key. */
    public static List<Column> columns(Connection c, String table) {
        String real = requireTable(c, table);
        try {
            DatabaseMetaData md = c.getMetaData();
            java.util.Set<String> pks = new java.util.HashSet<>();
            try (ResultSet rs = md.getPrimaryKeys(c.getCatalog(), null, real)) {
                while (rs.next()) pks.add(rs.getString("COLUMN_NAME"));
            }
            List<Column> out = new ArrayList<>();
            try (ResultSet rs = md.getColumns(c.getCatalog(), null, real, "%")) {
                while (rs.next()) {
                    String name = rs.getString("COLUMN_NAME");
                    out.add(new Column(name, rs.getString("TYPE_NAME"), pks.contains(name)));
                }
            }
            if (out.isEmpty()) throw new DbAdminException("No columns for table: " + table);
            return out;
        } catch (SQLException e) {
            throw new DbAdminException("Could not read columns of " + table + ": " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ read

    /**
     * A page of rows. {@code equals} adds AND-ed exact filters (e.g. {@code uuid=<id>} for the per-player view);
     * {@code search} adds an OR-ed {@code LIKE %search%} across all columns. Both are optional.
     */
    public static Page select(Connection c, String table, String search, Map<String, String> equals,
                              int limit, int offset) {
        String real = requireTable(c, table);
        List<Column> cols = columns(c, real);
        Map<String, String> canon = canonical(cols);
        int lim = Math.max(1, Math.min(limit, 500));
        int off = Math.max(0, offset);

        List<String> params = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        if (equals != null && !equals.isEmpty()) {
            for (Map.Entry<String, String> e : equals.entrySet()) {
                where.append(where.isEmpty() ? " WHERE " : " AND ");
                where.append(quote(c, require(canon, e.getKey()))).append(" = ?");
                params.add(e.getValue());
            }
        }
        if (search != null && !search.isBlank()) {
            where.append(where.isEmpty() ? " WHERE (" : " AND (");
            for (int i = 0; i < cols.size(); i++) {
                if (i > 0) where.append(" OR ");
                where.append(quote(c, cols.get(i).name())).append(" LIKE ?");
                params.add("%" + search + "%");
            }
            where.append(")");
        }

        String q = quote(c, real);
        try {
            long total;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + q + where)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    total = rs.getLong(1);
                }
            }
            List<Map<String, String>> rows = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM " + q + where + " LIMIT ? OFFSET ?")) {
                int idx = bind(ps, params);
                ps.setInt(idx++, lim);
                ps.setInt(idx, off);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData rmd = rs.getMetaData();
                    int n = rmd.getColumnCount();
                    while (rs.next()) {
                        Map<String, String> row = new LinkedHashMap<>();
                        for (int i = 1; i <= n; i++) row.put(rmd.getColumnLabel(i), rs.getString(i));
                        rows.add(row);
                    }
                }
            }
            return new Page(cols, rows, total);
        } catch (SQLException e) {
            throw new DbAdminException("Query failed on " + table + ": " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ write

    /** Parameterised UPDATE. {@code where} must be non-empty; both maps' keys are validated columns. */
    public static int update(Connection c, String table, Map<String, String> where, Map<String, String> set) {
        String real = requireTable(c, table);
        Map<String, String> canon = canonical(columns(c, real));
        if (set == null || set.isEmpty()) throw new DbAdminException("Nothing to update (no changed columns).");
        if (where == null || where.isEmpty()) throw new DbAdminException("Refusing UPDATE without a WHERE key.");

        StringBuilder sql = new StringBuilder("UPDATE ").append(quote(c, real)).append(" SET ");
        List<String> vals = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, String> e : set.entrySet()) {
            if (i++ > 0) sql.append(", ");
            sql.append(quote(c, require(canon, e.getKey()))).append(" = ?");
            vals.add(e.getValue());
        }
        sql.append(" WHERE ");
        i = 0;
        for (Map.Entry<String, String> e : where.entrySet()) {
            if (i++ > 0) sql.append(" AND ");
            sql.append(quote(c, require(canon, e.getKey()))).append(" = ?");
            vals.add(e.getValue());
        }
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, vals);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DbAdminException("Update failed on " + table + ": " + e.getMessage(), e);
        }
    }

    /** Parameterised DELETE. {@code where} must be non-empty; keys are validated columns. */
    public static int delete(Connection c, String table, Map<String, String> where) {
        String real = requireTable(c, table);
        Map<String, String> canon = canonical(columns(c, real));
        if (where == null || where.isEmpty()) throw new DbAdminException("Refusing DELETE without a WHERE key.");

        StringBuilder sql = new StringBuilder("DELETE FROM ").append(quote(c, real)).append(" WHERE ");
        List<String> vals = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, String> e : where.entrySet()) {
            if (i++ > 0) sql.append(" AND ");
            sql.append(quote(c, require(canon, e.getKey()))).append(" = ?");
            vals.add(e.getValue());
        }
        try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, vals);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DbAdminException("Delete failed on " + table + ": " + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static int bind(PreparedStatement ps, List<String> params) throws SQLException {
        int idx = 1;
        for (String p : params) ps.setString(idx++, p);
        return idx;
    }

    /** Resolve a table name to its exact schema casing, or throw if it is not a real user table. */
    private static String requireTable(Connection c, String table) {
        if (table != null) {
            for (String t : tables(c)) if (t.equalsIgnoreCase(table)) return t;
        }
        throw new DbAdminException("Unknown table: " + table);
    }

    /** Map lower-cased column name → exact schema casing. */
    private static Map<String, String> canonical(List<Column> cols) {
        Map<String, String> m = new LinkedHashMap<>();
        for (Column col : cols) m.put(col.name().toLowerCase(Locale.ROOT), col.name());
        return m;
    }

    /** Resolve a user-supplied column name to its canonical schema name, or throw. */
    private static String require(Map<String, String> canon, String column) {
        String real = column == null ? null : canon.get(column.toLowerCase(Locale.ROOT));
        if (real == null) throw new DbAdminException("Unknown column: " + column);
        return real;
    }

    /** Quote an identifier with the driver's own quote string, doubling any embedded quote char. */
    private static String quote(Connection c, String ident) {
        String qs;
        try {
            qs = c.getMetaData().getIdentifierQuoteString();
        } catch (SQLException e) {
            qs = "\"";
        }
        if (qs == null || qs.isBlank()) qs = "\"";
        return qs + ident.replace(qs, qs + qs) + qs;
    }
}
