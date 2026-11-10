// Runs once, when the MongoDB data volume is first created.
// Creates the analytics service's own user with access to its database only.
const database = db.getSiblingDB("heimdall_analytics");

database.createUser({
    user: process.env.GATEKEEPER_MONGO_USERNAME,
    pwd: process.env.GATEKEEPER_MONGO_PASSWORD,
    roles: [{ role: "readWrite", db: "heimdall_analytics" }]
});
