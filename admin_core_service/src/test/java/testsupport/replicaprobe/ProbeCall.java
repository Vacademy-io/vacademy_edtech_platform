package testsupport.replicaprobe;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A two-column row for ReplicaThenPrimaryRoutingTest.
 *
 * <p>Outside {@code vacademy.io} on purpose: the application scans {@code vacademy.io.*} for
 * entities, repositories and configurations, and a test that starts the whole application must
 * not pick this one up.
 */
@Entity(name = "ProbeCall")
@Table(name = "probe_call")
public class ProbeCall {

    @Id
    private String id;

    /** Which database the row was written to: "primary" or "replica". */
    private String source;

    protected ProbeCall() {
    }

    public String getSource() {
        return source;
    }
}
