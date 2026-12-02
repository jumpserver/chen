package org.jumpserver.chen.modules.oracle;

import org.jumpserver.chen.framework.datasource.Datasource;
import org.jumpserver.chen.framework.datasource.base.BaseConnectionManager;
import org.jumpserver.chen.framework.datasource.entity.DBConnectInfo;
import org.jumpserver.chen.framework.datasource.sql.SQL;

import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class OracleConnectionManager extends BaseConnectionManager {

    private static final String sidTemplate = "jdbc:oracle:thin:@${host}:${port}:${db}?oracle.jdbc.timezoneAsRegion=false&useUnicode=true&characterEncoding=UTF-8&oracle.jdbc.J2EE13Compliant=true";
    private static final String serviceTemplate = "jdbc:oracle:thin:@//${host}:${port}/${db}?oracle.jdbc.timezoneAsRegion=false&useUnicode=true&characterEncoding=UTF-8&oracle.jdbc.J2EE13Compliant=true";
    private static final long PING_TIMEOUT_SECONDS = 20;
    private String jdbcUrl;

    public OracleConnectionManager(DBConnectInfo connectInfo, Datasource datasource) {
        super(connectInfo, datasource);
        this.sqlActuator = new OracleActuator(this);
    }

    @Override
    public String getDriverClassName() {
        return "oracle.jdbc.driver.OracleDriver";
    }


    @Override
    public void ping() {
        var sidUrl = this.getConnectInfo().toJDBCUrl(sidTemplate);
        var serviceUrl = this.getConnectInfo().toJDBCUrl(serviceTemplate);

        Properties props = new Properties();
        if (this.getConnectInfo().getOptions().containsKey("internal_logon")) {
            props.setProperty("internal_logon", this.getConnectInfo().getOptions().get("internal_logon").toString());
        }
        // Bound the path that can hang inside ojdbc Driver.connect().
        props.setProperty("oracle.net.CONNECT_TIMEOUT", "10000");
        props.setProperty("oracle.jdbc.ReadTimeout", "15000");

        var pool = Executors.newFixedThreadPool(2);

        CompletableFuture<ConnectionAttempt> f1 = CompletableFuture.supplyAsync(
                () -> this.attemptConnection(sidUrl, props), pool
        );

        CompletableFuture<ConnectionAttempt> f2 = CompletableFuture.supplyAsync(
                () -> this.attemptConnection(serviceUrl, props), pool
        );

        CompletableFuture<Void> combinedFuture = CompletableFuture.allOf(f1, f2);
        try {
            try {
                combinedFuture.get(PING_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                f1.cancel(true);
                f2.cancel(true);
            }

            var sidAttempt = completedAttempt(f1, "SID");
            var serviceNameAttempt = completedAttempt(f2, "ServiceName");
            this.jdbcUrl = sidAttempt.jdbcUrl() != null ? sidAttempt.jdbcUrl() : serviceNameAttempt.jdbcUrl();
            if (this.jdbcUrl == null) {
                throw connectionFailed(sidAttempt.error(), serviceNameAttempt.error());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Error occurred while pinging database", e);
        } catch (ExecutionException e) {
            throw new RuntimeException("Error occurred while pinging database", e);
        } finally {
            pool.shutdownNow();
        }
    }

    private static ConnectionAttempt completedAttempt(CompletableFuture<ConnectionAttempt> future, String name) {
        if (!future.isDone() || future.isCancelled() || future.isCompletedExceptionally()) {
            return new ConnectionAttempt(null, new SQLException(name + " probe timed out"));
        }
        return future.getNow(new ConnectionAttempt(null, new SQLException(name + " probe returned empty")));
    }

    private ConnectionAttempt attemptConnection(String jdbcUrl, Properties props) {
        try {
            this.ping(jdbcUrl, props);
            return new ConnectionAttempt(jdbcUrl, null);
        } catch (SQLException e) {
            return new ConnectionAttempt(null, e);
        }
    }

    private RuntimeException connectionFailed(SQLException sidError, SQLException serviceNameError) {
        var message = Objects.equals(sidError.getMessage(), serviceNameError.getMessage())
                ? sidError.getMessage()
                : "SID: %s; ServiceName: %s".formatted(sidError.getMessage(), serviceNameError.getMessage());
        var error = new RuntimeException(message, sidError);
        error.addSuppressed(serviceNameError);
        return error;
    }

    private record ConnectionAttempt(String jdbcUrl, SQLException error) {}

    private static final String SQL_GET_VERSION = "select concat(product,concat(version,status)) as version from product_component_version  where  product like 'Oracle%'";

    @Override
    public String getVersion() throws SQLException {
        var result = this.sqlActuator.execute(SQL.of(SQL_GET_VERSION));
        return (String) result.getData().get(0).get(0);
    }

    @Override
    public String getJDBCUrl() {
        return this.jdbcUrl;
    }


    @Override
    public String getDisplayJDBCUrl() {
        return this.getConnectInfo().toDisplayJDBCUrl(sidTemplate);
    }


    @Override
    public String getJDBCUrl(String database) {
        return this.jdbcUrl;
    }


}
