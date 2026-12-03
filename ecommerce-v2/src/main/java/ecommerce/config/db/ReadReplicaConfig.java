package ecommerce.config.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Map;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * نسخة القراءة (Read Replica): تُفعَّل فقط إذا ضُبط DB_REPLICA_URL.
 *
 *   الكتابة وكل ما هو داخل معاملة عادية  --> primary  (db)
 *   المعاملات @Transactional(readOnly = true) --> replica (db-replica)
 *   الطلب مُجبَر على الأساسية (DbRoute.primary)  --> primary
 *
 * LazyConnectionDataSourceProxy ضروري: يؤخر أخذ الاتصال الحقيقي حتى أول استعلام،
 * أي بعد أن يعرف Spring أن المعاملة readOnly. بدونه يُختار الاتصال قبل ضبط العلامة فيذهب كل شيء للأساسية.
 */
@Configuration
@ConditionalOnExpression("'${app.datasource.replica.url:}' != ''")
public class ReadReplicaConfig {

    private static final Logger log = LoggerFactory.getLogger(ReadReplicaConfig.class);

    @Bean(destroyMethod = "close")
    HikariDataSource primaryPool(@Value("${spring.datasource.url}") String url,
                                 @Value("${spring.datasource.username}") String user,
                                 @Value("${spring.datasource.password}") String password,
                                 @Value("${app.datasource.primary.pool-size:10}") int size) {
        return pool("primary", url, user, password, size, false);
    }

    @Bean(destroyMethod = "close")
    HikariDataSource replicaPool(@Value("${app.datasource.replica.url}") String url,
                                 @Value("${app.datasource.replica.username}") String user,
                                 @Value("${app.datasource.replica.password}") String password,
                                 @Value("${app.datasource.replica.pool-size:10}") int size) {
        return pool("replica", url, user, password, size, true);
    }

    @Bean
    @Primary
    public DataSource dataSource(@Qualifier("primaryPool") HikariDataSource primaryPool,
                                 @Qualifier("replicaPool") HikariDataSource replicaPool) {
        RoutingDataSource routing = new RoutingDataSource();
        routing.setTargetDataSources(Map.<Object, Object>of(DbRoute.Target.PRIMARY, primaryPool, DbRoute.Target.REPLICA, replicaPool));
        routing.setDefaultTargetDataSource(primaryPool);
        routing.afterPropertiesSet();
        log.info("Read replica enabled: read-only transactions -> {}", replicaPool.getJdbcUrl());
        return new LazyConnectionDataSourceProxy(routing);
    }

    private static HikariDataSource pool(String name, String url, String user, String password, int size, boolean readOnly) {
        HikariConfig c = new HikariConfig();
        c.setPoolName(name);
        c.setJdbcUrl(url);
        c.setUsername(user);
        c.setPassword(password);
        c.setMaximumPoolSize(size);
        c.setReadOnly(readOnly);
        return new HikariDataSource(c);
    }

    static class RoutingDataSource extends AbstractRoutingDataSource {
        private static final Logger routeLog = LoggerFactory.getLogger("ecommerce.db.route");

        @Override
        protected Object determineCurrentLookupKey() {
            DbRoute.Target target = !DbRoute.isPrimaryForced() && TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    ? DbRoute.Target.REPLICA
                    : DbRoute.Target.PRIMARY;
            // LOG_DB_ROUTE=debug يطبع وجهة كل اتصال (لإثبات التوجيه أثناء العرض)
            routeLog.debug("{} -> {}", TransactionSynchronizationManager.getCurrentTransactionName(), target);
            return target;
        }
    }
}
