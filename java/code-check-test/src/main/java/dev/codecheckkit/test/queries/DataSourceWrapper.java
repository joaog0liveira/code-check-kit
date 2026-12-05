package dev.codecheckkit.test.queries;

import java.lang.reflect.Modifier;
import java.util.List;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSource;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;

/**
 * Passa as conexões de um {@code DataSource} pelo contador. O objeto devolvido continua sendo do mesmo tipo,
 * para quem depende dele (métricas do pool, por exemplo) não quebrar.
 */
final class DataSourceWrapper {

    /** Um DataSource pode delegar a outro, também contado: só a execução de fora vale. */
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    private static final QueryExecutionListener COUNTER = new QueryExecutionListener() {
        @Override
        public void beforeQuery(ExecutionInfo execution, List<QueryInfo> queries) {
            DEPTH.set(DEPTH.get() + 1);
        }

        @Override
        public void afterQuery(ExecutionInfo execution, List<QueryInfo> queries) {
            DEPTH.set(DEPTH.get() - 1);
            if (DEPTH.get() == 0 && !queries.isEmpty()) {
                QueryRecorder.record(queries.getFirst().getQuery());
            }
        }
    };

    private DataSourceWrapper() {}

    static DataSource wrap(DataSource target) {
        ProxyDataSource counting = ProxyDataSourceBuilder.create(target).listener(COUNTER).build();
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(!Modifier.isFinal(target.getClass().getModifiers()));
        factory.addAdvice((MethodInterceptor) invocation -> {
            if (!invocation.getMethod().getName().equals("getConnection")) {
                return invocation.proceed();
            }
            Object[] arguments = invocation.getArguments();
            return arguments.length == 0 ? counting.getConnection()
                    : counting.getConnection((String) arguments[0], (String) arguments[1]);
        });
        return (DataSource) factory.getProxy();
    }
}
