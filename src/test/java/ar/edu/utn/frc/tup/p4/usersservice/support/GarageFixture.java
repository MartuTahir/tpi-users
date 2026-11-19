package ar.edu.utn.frc.tup.p4.usersservice.support;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

import java.io.IOException;

/** Reusable throwaway Garage S3-compatible store for integration tests. */
public final class GarageFixture {

    private static final String CONFIG = """
            metadata_dir="/var/lib/garage/meta"
            data_dir="/var/lib/garage/data"
            db_engine="sqlite"
            replication_factor=1
            rpc_bind_addr="[::]:3901"
            rpc_public_addr="127.0.0.1:3901"
            [s3_api]
            s3_region="garage"
            api_bind_addr="[::]:3900"
            [admin]
            api_bind_addr="[::]:3903"
            """;

    /** Seconds to wait for the RPC server of a freshly started node. */
    private static final int RPC_ATTEMPTS = 30;

    private final GenericContainer<?> container;
    private final String accessKey;
    private final String secretKey;

    private GarageFixture(GenericContainer<?> container, String accessKey, String secretKey) {
        this.container = container;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    /** Starts Garage and provisions a bucket and read/write key. */
    public static GarageFixture start(String bucket) {
        GenericContainer<?> garage = new GenericContainer<>("dxflrs/garage:v2.3.0")
                .withExposedPorts(3900)
                .withEnv("GARAGE_RPC_SECRET", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                .withEnv("GARAGE_ADMIN_TOKEN", "test-admin-token")
                .withEnv("GARAGE_METRICS_TOKEN", "test-metrics-token")
                .withCopyToContainer(Transferable.of(CONFIG), "/etc/garage.toml")
                .waitingFor(Wait.forListeningPort());
        garage.start();
        try {
            String nodeId = null;
            for (int attempt = 0; attempt < 30 && nodeId == null; attempt++) {
                var result = garage.execInContainer("/garage", "node", "id", "-q");
                if (result.getExitCode() == 0 && result.getStdout().contains("@")) {
                    nodeId = result.getStdout().trim().split("@")[0];
                } else {
                    Thread.sleep(1000);
                }
            }
            if (nodeId == null) {
                throw new IllegalStateException("Garage did not report its node id");
            }
            runWhenRpcIsUp(garage, "layout", "assign", "-z", "tpi", "-c", "1G", nodeId);
            run(garage, "layout", "apply", "--version", "1");
            run(garage, "bucket", "create", bucket);
            String key = run(garage, "key", "create", "users-service");
            run(garage, "bucket", "allow", "--read", "--write", bucket, "--key", "users-service");
            return new GarageFixture(garage, field(key, "Key ID:"), field(key, "Secret key:"));
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Could not prepare Garage", e);
        }
    }

    public String endpoint() {
        return "http://" + container.getHost() + ":" + container.getMappedPort(3900);
    }

    public String accessKey() {
        return accessKey;
    }

    public String secretKey() {
        return secretKey;
    }

    /**
     * Executes a Garage CLI command that talks to the node over RPC. `node id` answers as soon as
     * the process is up, but the RPC server can still be starting: the first call may find no one
     * listening, so it is retried for a few seconds.
     */
    private static void runWhenRpcIsUp(GenericContainer<?> container, String... args)
            throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                run(container, args);
                return;
            } catch (IllegalStateException e) {
                boolean notReady = e.getMessage() != null && e.getMessage().contains("Unable to connect");
                if (!notReady || attempt >= RPC_ATTEMPTS) {
                    throw e;
                }
                Thread.sleep(1000);
            }
        }
    }

    /** Executes a Garage CLI command. */
    public String exec(String... args) throws IOException, InterruptedException {
        return run(container, args);
    }

    private static String run(GenericContainer<?> container, String... args)
            throws IOException, InterruptedException {
        String[] command = new String[args.length + 1];
        command[0] = "/garage";
        System.arraycopy(args, 0, command, 1, args.length);
        var result = container.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("garage " + String.join(" ", args) + " failed: " + result.getStderr());
        }
        return result.getStdout();
    }

    private static String field(String output, String label) {
        return output.lines().filter(line -> line.trim().startsWith(label))
                .map(line -> line.substring(line.indexOf(':') + 1).trim()).findFirst().orElseThrow();
    }
}
