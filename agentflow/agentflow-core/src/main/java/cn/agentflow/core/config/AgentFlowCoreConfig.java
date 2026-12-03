package cn.agentflow.core.config;

import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

/**
 * Explicit @Primary DataSource & SqlSessionFactory for the {@code agentflow} business database
 * so it coexists cleanly with Disjob Supervisor's {@code disjobDataSource} without bean clashes.
 */
@Configuration
@MapperScan(
    basePackages = "cn.agentflow.core.mapper",
    sqlSessionFactoryRef = "agentFlowSqlSessionFactory"
)
public class AgentFlowCoreConfig {

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    public DataSourceProperties agentFlowDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean(name = "agentFlowDataSource")
    @Primary
    public DataSource agentFlowDataSource(
        @Qualifier("agentFlowDataSourceProperties") DataSourceProperties props
    ) {
        return props.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    @Bean(name = "agentFlowSqlSessionFactory")
    @Primary
    public SqlSessionFactory agentFlowSqlSessionFactory(
        @Qualifier("agentFlowDataSource") DataSource dataSource
    ) throws Exception {
        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        org.apache.ibatis.session.Configuration cfg = new org.apache.ibatis.session.Configuration();
        cfg.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(cfg);
        return factory.getObject();
    }

    @Bean(name = "agentFlowTransactionManager")
    @Primary
    public PlatformTransactionManager agentFlowTransactionManager(
        @Qualifier("agentFlowDataSource") DataSource dataSource
    ) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean(name = "agentFlowTransactionTemplate")
    @Primary
    public TransactionTemplate agentFlowTransactionTemplate(
        @Qualifier("agentFlowTransactionManager") PlatformTransactionManager txManager
    ) {
        return new TransactionTemplate(txManager);
    }
}
