/*
 * Copyright (C) 2022 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.geotools.featuresources;

import static org.geotools.data.sqlserver.SQLServerDataStoreFactory.GEOMETRY_METADATA_TABLE;
import static org.geotools.jdbc.JDBCDataStoreFactory.DATABASE;
import static org.geotools.jdbc.JDBCDataStoreFactory.DBTYPE;
import static org.geotools.jdbc.JDBCDataStoreFactory.EXPOSE_PK;
import static org.geotools.jdbc.JDBCDataStoreFactory.FETCHSIZE;
import static org.geotools.jdbc.JDBCDataStoreFactory.HOST;
import static org.geotools.jdbc.JDBCDataStoreFactory.MAXWAIT;
import static org.geotools.jdbc.JDBCDataStoreFactory.PASSWD;
import static org.geotools.jdbc.JDBCDataStoreFactory.PK_METADATA_TABLE;
import static org.geotools.jdbc.JDBCDataStoreFactory.PORT;
import static org.geotools.jdbc.JDBCDataStoreFactory.SCHEMA;
import static org.geotools.jdbc.JDBCDataStoreFactory.USER;
import static org.tailormap.api.persistence.json.JDBCConnectionProperties.DbtypeEnum.ORACLE;
import static org.tailormap.api.persistence.json.JDBCConnectionProperties.DbtypeEnum.POSTGIS;
import static org.tailormap.api.persistence.json.JDBCConnectionProperties.DbtypeEnum.SQLSERVER;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.geotools.api.data.DataStore;
import org.geotools.data.postgis.PostgisNGDataStoreFactory;
import org.geotools.data.sqlserver.SQLServerDataStoreFactory;
import org.tailormap.api.persistence.TMFeatureSource;
import org.tailormap.api.persistence.json.JDBCConnectionProperties;
import org.tailormap.api.persistence.json.ServiceAuthentication;

public class JDBCFeatureSourceHelper extends FeatureSourceHelper {
  private static final Map<JDBCConnectionProperties.DbtypeEnum, Integer> defaultPorts =
      Map.of(POSTGIS, 5432, ORACLE, 1521, SQLSERVER, 1433);

  @Override
  public DataStore createDataStore(TMFeatureSource tmfs, Integer timeout) throws IOException {
    if (tmfs.getProtocol() != TMFeatureSource.Protocol.JDBC) {
      throw new IllegalArgumentException(tmfs.getProtocol().getValue());
    }
    Objects.requireNonNull(tmfs.getJdbcConnection());
    Objects.requireNonNull(tmfs.getAuthentication());
    if (tmfs.getAuthentication().getMethod() != ServiceAuthentication.MethodEnum.PASSWORD) {
      throw new IllegalArgumentException(
          tmfs.getAuthentication().getMethod().getValue());
    }

    JDBCConnectionProperties c = tmfs.getJdbcConnection();
    String connectionOpts = Optional.ofNullable(c.getAdditionalProperties())
        .map(props -> props.get("connectionOptions"))
        .orElse("");

    Map<String, Object> params = new HashMap<>();
    // database specific settings
    Objects.requireNonNull(c.getDbtype());
    switch (c.getDbtype()) {
      case POSTGIS -> {
        // use spatial index to estimate the extents
        params.put(PostgisNGDataStoreFactory.ESTIMATED_EXTENTS.key, true);
        if (!connectionOpts.contains("ApplicationName")) {
          connectionOpts = connectionOpts
              + (connectionOpts.contains("?") ? "&" : "?")
              + "ApplicationName=tailormap-api";
        }
        // Without this, the driver sends the application name with a "SET application_name" statement after
        // connecting instead of in the startup packet: an extra round trip for every connection, and the
        // "connection authorized" server log line doesn't show the application name.
        if (!connectionOpts.contains("assumeMinServerVersion")) {
          connectionOpts += (connectionOpts.endsWith("&") ? "" : "&") + "assumeMinServerVersion=9.0";
        }
        // The options are part of the database name: PostgisNGDataStoreFactory appends its own
        // "?reWriteBatchedInserts=..." to it. Without a trailing "&" that becomes part of the value of the last
        // option (for instance "tailormap-api?reWriteBatchedInserts=false" as application_name). With the
        // trailing "&", it becomes an unknown parameter the driver ignores. That's no problem: we don't set the
        // GeoTools reWriteBatchedInserts param, so its value is false, which is also the driver default. This
        // works for no options in the feature source, options with or without ApplicationName, and options that
        // already end with "&".
        if (!connectionOpts.endsWith("&")) {
          connectionOpts += "&";
        }
      }
      case SQLSERVER -> {
        // use spatial index to estimate the extents
        params.put(SQLServerDataStoreFactory.ESTIMATED_EXTENTS.key, true);
        // we need this for mssql to determine a feature type on an empty table
        params.put(GEOMETRY_METADATA_TABLE.key, "geometry_columns");
        if (!connectionOpts.contains("applicationName")) {
          // see
          // https://learn.microsoft.com/en-us/sql/connect/jdbc/building-the-connection-url?view=sql-server-ver16
          connectionOpts = connectionOpts + ";applicationName=tailormap-api";
        }
      }
      case ORACLE -> {
        // No specific settings for Oracle
        // We could set v$session.program, but the default JVM main class name (TailormapApiApplication) is good
        // enough
      }
    }

    params.put(DBTYPE.key, c.getDbtype().getValue());
    params.put(HOST.key, c.getHost());
    params.put(PORT.key, c.getPort() != null ? c.getPort() : defaultPorts.get(c.getDbtype()));
    params.put(DATABASE.key, c.getDatabase() + connectionOpts);
    params.put(SCHEMA.key, c.getSchema());
    params.put(USER.key, tmfs.getAuthentication().getUsername());
    params.put(PASSWD.key, tmfs.getAuthentication().getPassword());
    params.put(FETCHSIZE.key, c.getFetchSize());
    params.put(EXPOSE_PK.key, true);
    params.put(PK_METADATA_TABLE.key, c.getPrimaryKeyMetadataTable());
    params.put(MAXWAIT.key, timeout);

    return openDatastore(params, PASSWD.key);
  }
}
