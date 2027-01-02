package vacademy.io.admin_core_service.features.intake.entity;

import jakarta.persistence.*;
import lombok.*;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Date;
import java.util.List;

/** The intake a lead list collects for, and whether its form asks which programme. */
@Entity
@Table(name = "lead_list_intake")
@Getter
@Setter
@NoArgsConstructor
public class LeadListIntake {

    @Id
    @Column(name = "audience_id")
    private String audienceId;

    @Column(name = "intake_id", nullable = false)
    private String intakeId;

    /** True: the form asks. False: every lead gets the list's own programmes. */
    @Column(name = "ask_visitor", nullable = false)
    private boolean askVisitor;

    @Column(name = "max_choices", nullable = false)
    private int maxChoices = 1;

    /** Comma separated. Empty = every programme of the intake when asking, none when not. */
    @Column(name = "programme_ids")
    private String programmeIds;

    @Column(name = "updated_at")
    private Date updatedAt = new Date();

    public List<String> programmeIdList() {
        return StringUtils.hasText(programmeIds) ? Arrays.asList(programmeIds.split(",")) : List.of();
    }
}
