package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Route versions saved before header masking hold REQUEST/ADD header values (often upstream
 * credentials) in plain text, and tenants can read them back through version history. This
 * removes them, matching what RouteResponse.from writes for new versions.
 */
public class V6__mask_header_values_in_route_snapshots extends BaseJavaMigration {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();

        try(Statement select = connection.createStatement();
            ResultSet rows = select.executeQuery("SELECT id, configuration_snapshot FROM route_configuration_versions");
            PreparedStatement update = connection.prepareStatement(
                    "UPDATE route_configuration_versions SET configuration_snapshot = ? WHERE id = ?")) {

            while(rows.next()) {
                String masked = mask(rows.getString(2));
                if(masked != null) {
                    update.setString(1, masked);
                    update.setLong(2, rows.getLong(1));
                    update.addBatch();
                }
            }
            update.executeBatch();
        }
    }

    /** The snapshot with REQUEST/ADD values removed, or null when there was nothing to change. */
    static String mask(String snapshot) {
        JsonNode root;
        try {
            root = JSON.readTree(snapshot);
        }
        catch(RuntimeException exception) {
            return null; // not JSON: leave it alone
        }

        boolean changed = false;
        for(JsonNode rule : root.path("headerRules")) {
            if(rule instanceof ObjectNode
                    && "REQUEST".equalsIgnoreCase(rule.path("direction").asString(""))
                    && "ADD".equalsIgnoreCase(rule.path("action").asString(""))
                    && !rule.path("valueMasked").asBoolean(false)) {
                ((ObjectNode) rule).putNull("headerValue");
                ((ObjectNode) rule).put("valueMasked", true);
                changed = true;
            }
        }
        return changed ? JSON.writeValueAsString(root) : null;
    }
}
