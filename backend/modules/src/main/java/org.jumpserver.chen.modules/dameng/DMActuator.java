package org.jumpserver.chen.modules.dameng;

import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.statement.SQLAlterTableAddColumn;
import com.alibaba.druid.sql.ast.statement.SQLAlterTableStatement;
import com.alibaba.druid.sql.visitor.SQLASTOutputVisitor;
import org.jumpserver.chen.framework.datasource.ConnectionManager;
import org.jumpserver.chen.framework.datasource.base.BaseSQLActuator;
import org.jumpserver.chen.framework.datasource.sql.SQL;
import org.jumpserver.chen.framework.datasource.sql.SQLExecutePlan;
import org.jumpserver.chen.framework.datasource.sql.SQLIdentifier;
import org.jumpserver.chen.framework.datasource.sql.SQLQueryParams;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public class DMActuator extends BaseSQLActuator {
    public DMActuator(ConnectionManager connectionManager) {
        super(connectionManager);
    }

    public DMActuator(DMActuator sqlActuator, Connection connection) {
        super(sqlActuator, connection);
    }

    @Override
    public List<String> parseSQL(SQL sql) {
        var dbType = getDbType();
        return SQLUtils.parseStatements(sql.getSql(), dbType).stream().map(stmt -> {
            if (!(stmt instanceof SQLAlterTableStatement)) {
                return SQLUtils.toSQLString(stmt, dbType);
            }
            var out = new StringBuilder();
            stmt.accept(new SQLASTOutputVisitor(out, dbType) {
                @Override
                public boolean visit(SQLAlterTableAddColumn add) {
                    if (add.isIfNotExists() || add.getRestrict() != null || add.isCascade()) {
                        return super.visit(add);
                    }
                    // Druid's DM parser cannot reparse its default ADD (...) output.
                    print0("ADD COLUMN ");
                    printAndAccept(add.getColumns(), ", ");
                    return false;
                }
            });
            return out.toString();
        }).toList();
    }

    @Override
    public String getCurrentSchema() throws SQLException {
        var result = this.execute(SQL.of("SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL"));
        return (String) result.getData().get(0).get(0);
    }

    @Override
    public List<String> getSchemas() throws SQLException {
        var result = this.execute(SQL.of("SELECT NAME FROM SYSOBJECTS t WHERE t.TYPE$ ='SCH'"));
        return result.getData().stream().map(row -> (String) row.get(0)).toList();
    }

    @Override
    public void changeSchema(String schema) throws SQLException {
        var identifier = SQLIdentifier.quote(this.getDbType(), schema);
        this.execute(SQL.of("set schema " + identifier));
    }


    @Override
    public SQLExecutePlan createPlan(String schema, String table, SQLQueryParams sqlQueryParams) throws SQLException {
        var sql = SQL.of("select * from ?.?", schema, table);
        return this.createPlan(sql, sqlQueryParams);
    }
}
