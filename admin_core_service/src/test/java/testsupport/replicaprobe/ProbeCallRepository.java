package testsupport.replicaprobe;

import org.springframework.data.jpa.repository.JpaRepository;

/** A plain Spring Data repository, read-only by default like every other one. */
public interface ProbeCallRepository extends JpaRepository<ProbeCall, String> {
}
