/**
 * Student Data Enrichment Service
 *
 * Builds the per-learner record a bulk email's variables are filled from: the learner's own row
 * plus cached institute details. NO hardcoded or generated data.
 */

export interface EnrichedStudentData {
    // Basic student info
    user_id: string;
    full_name: string;
    email: string;
    mobile_number: string;
    username: string;
    created_at: string;
    enrollment_number: string;
    student_unique_link: string;

    // Course data
    course_name?: string;
    course_description?: string;
    course_price?: string;
    course_duration?: string;
    course_start_date?: string;
    course_end_date?: string;
    course_instructor?: string;

    // Batch data
    batch_name?: string;
    batch_id?: string;
    batch_start_date?: string;
    batch_end_date?: string;

    // Institute data
    institute_id?: string;
    institute_name?: string;
    institute_address?: string;
    institute_phone?: string;
    institute_email?: string;
    institute_website?: string;
    institute_logo?: string;

    // Attendance data
    attendance_status?: string;
    attendance_date?: string;
    attendance_percentage?: string;
    attendance_total_classes?: string;
    attendance_attended_classes?: string;
    attendance_last_class_date?: string;

    // Live class data
    live_class_title?: string;
    live_class_name?: string;
    live_class_date?: string;
    live_class_time?: string;
    live_class_start_time?: string;
    live_class_end_time?: string;
    live_class_duration?: string;
    live_class_instructor?: string;
    live_class_link?: string;
    live_class_meeting_link?: string;
    live_class_meeting_id?: string;
    live_class_password?: string;
    live_class_platform?: string;
    live_class_room?: string;
    live_class_notes?: string;
    live_class_description?: string;
    live_class_batch?: string;
    live_class_recording_link?: string;
    live_class_status?: string;
    next_live_class_date?: string;
    next_live_class_time?: string;
    next_live_class_title?: string;

    // Referral data
    referral_code?: string;
    referral_link?: string;
    referral_count?: string;
    referral_rewards?: string;
    referral_bonus?: string;
    referral_status?: string;
    referred_by?: string;
    referred_by_name?: string;
    referral_date?: string;
    referral_program_start?: string;
    referral_program_end?: string;
    referral_terms?: string;
    referral_benefits?: string;
    referral_custom_content?: string;

    // Student details
    student_name?: string;
    student_email?: string;
    student_phone?: string;
    student_id?: string;
    registration_date?: string;

    // Custom fields
    custom_field_1?: string;
    custom_field_2?: string;
}

export interface DataEnrichmentOptions {
    includeCourse?: boolean;
    includeBatch?: boolean;
    includeInstitute?: boolean;
    includeAttendance?: boolean;
    includeLiveClass?: boolean;
    includeReferral?: boolean;
    includeCustomFields?: boolean;
}

export class StudentDataEnrichmentService {
    /**
     * One record per learner, from the learner's row and the cached institute details. Makes no
     * request per learner.
     *
     * Course, batch, attendance, live class and referral details used to be fetched here per
     * learner, all at once, from admin-core endpoints that were never built: every call returned
     * 404, so those values were always empty, and a send to tens of thousands of learners fired
     * tens of thousands of requests at admin-core. The options and used variables are still
     * accepted so callers need not change.
     */
    async enrichStudentData(
        students: any[],
        // eslint-disable-next-line @typescript-eslint/no-unused-vars
        _options: DataEnrichmentOptions = {},
        // eslint-disable-next-line @typescript-eslint/no-unused-vars
        _usedVariables: string[] = []
    ): Promise<EnrichedStudentData[]> {
        try {
            // Get institute data from cache first (no API call needed)
            const instituteData = await this.getCachedInstituteData();

            const enrichedStudents: EnrichedStudentData[] = await Promise.all(
                students.map(async (student) => {
                    const enriched: EnrichedStudentData = {
                        // Basic student info (already available)
                        user_id: student.user_id,
                        full_name: student.full_name,
                        email: student.email,
                        mobile_number: student.mobile_number,
                        username: student.username,
                        created_at: student.created_at,
                        enrollment_number: student.institute_enrollment_id || student.user_id,
                        student_unique_link: this.generateStudentLink(student.user_id),
                    };

                    // Add institute data from cache
                    if (instituteData) {
                        enriched.institute_id = instituteData.institute_id;
                        enriched.institute_name = instituteData.institute_name;
                        enriched.institute_address = instituteData.institute_address;
                        enriched.institute_phone = instituteData.institute_phone;
                        enriched.institute_email = instituteData.institute_email;
                        enriched.institute_website = instituteData.institute_website;
                        enriched.institute_logo = instituteData.institute_logo;
                    }

                    return enriched;
                })
            );

            return enrichedStudents;
        } catch (error) {
            // Return basic student data without enrichment
            return this.createBasicEnrichedStudents(students);
        }
    }

    /**
     * Create basic enriched students with only available data
     */
    private async createBasicEnrichedStudents(students: any[]): Promise<EnrichedStudentData[]> {
        return await Promise.all(
            students.map(async (student) => {
                const enriched: EnrichedStudentData = {
                    user_id: student.user_id,
                    full_name: student.full_name,
                    email: student.email,
                    mobile_number: student.mobile_number,
                    username: student.username,
                    created_at: student.created_at,
                    enrollment_number: student.institute_enrollment_id || student.user_id,
                    student_unique_link: this.generateStudentLink(student.user_id),
                };

                return enriched;
            })
        );
    }

    /**
     * Get cached institute data from multiple sources
     */
    private async getCachedInstituteData(): Promise<any> {
        try {
            const instituteId = this.getCurrentInstituteId();
            if (!instituteId) {
                return null;
            }

            // 1. Try localStorage with institute ID as key (most common and fastest)
            const localStorageData = this.getInstituteDataFromLocalStorage(instituteId);
            if (localStorageData) return localStorageData;

            // 2. Try Zustand store (most reliable)
            const storeData = await this.getInstituteDataFromStore();
            if (storeData) return storeData;

            // 3. Try domain routing cache
            const domainData = await this.getInstituteDataFromDomainCache();
            if (domainData) return domainData;

            // 4. No cached data found
            return null;
        } catch (error) {
            return null;
        }
    }

    /**
     * Get institute data from localStorage
     */
    private getInstituteDataFromLocalStorage(instituteId: string): any | null {
        try {
            const data = localStorage.getItem(instituteId);
            if (data) {
                const parsed = JSON.parse(data);
                return {
                    institute_id: instituteId,
                    institute_name: parsed.institute_name || parsed.name,
                    institute_address: parsed.address,
                    institute_phone: parsed.phone,
                    institute_email: parsed.email,
                    institute_website: parsed.websiteUrl,
                    institute_logo: parsed.instituteLogoUrl || parsed.instituteLogoFileId,
                };
            }
        } catch (error) {
        }
        return null;
    }

    /**
     * Get institute data from Zustand store
     */
    private async getInstituteDataFromStore(): Promise<any | null> {
        try {
            const { useInstituteDetailsStore } = await import(
                '@/stores/students/students-list/useInstituteDetailsStore'
            );
            const store = useInstituteDetailsStore.getState();
            if (store.instituteDetails) {
                return {
                    institute_id: store.instituteDetails.id,
                    institute_name: store.instituteDetails.institute_name,
                    institute_address: store.instituteDetails.address,
                    institute_phone: store.instituteDetails.phone,
                    institute_email: store.instituteDetails.email,
                    institute_website: store.instituteDetails.website_url,
                    institute_logo: store.instituteDetails.institute_logo_file_id,
                };
            }
        } catch (error) {
        }
        return null;
    }

    /**
     * Get institute data from domain cache
     */
    private async getInstituteDataFromDomainCache(): Promise<any | null> {
        try {
            const { getCachedInstituteBranding } = await import('@/services/domain-routing');
            const domainCache = getCachedInstituteBranding();
            if (domainCache) {
                return {
                    institute_id: domainCache.instituteId,
                    institute_name: domainCache.instituteName,
                    institute_address: '',
                    institute_phone: '',
                    institute_email: '',
                    institute_website: '',
                    institute_logo:
                        domainCache.instituteLogoUrl || domainCache.instituteLogoFileId || '',
                };
            }
        } catch (error) {
        }
        return null;
    }

    /**
     * Generate student link
     */
    private generateStudentLink(userId: string): string {
        const baseUrl = window.location.origin;
        return `${baseUrl}/student/login?ref=${userId}`;
    }

    /**
     * Get current institute ID
     */
    private getCurrentInstituteId(): string | undefined {
        try {
            return (
                localStorage.getItem('selectedInstituteId') ||
                sessionStorage.getItem('selectedInstituteId') ||
                undefined
            );
        } catch {
            return undefined;
        }
    }

    /**
     * Get available variables for a specific context
     */
    getAvailableVariablesForContext(context: string): string[] {
        const baseVariables = [
            '{{current_date}}',
            '{{current_time}}',
            '{{year}}',
            '{{month}}',
            '{{day}}',
            '{{custom_message_text}}',
            '{{support_email}}',
            '{{support_link}}',
        ];

        const contextVariables: Record<string, string[]> = {
            'student-management': [
                ...baseVariables,
                '{{name}}',
                '{{student_name}}',
                '{{email}}',
                '{{student_email}}',
                '{{mobile_number}}',
                '{{student_phone}}',
                '{{student_id}}',
                '{{enrollment_number}}',
                '{{username}}',
                '{{registration_date}}',
                '{{student_unique_link}}',
                '{{course_name}}',
                '{{course_description}}',
                '{{course_price}}',
                '{{batch_name}}',
                '{{batch_id}}',
                '{{batch_start_date}}',
                '{{batch_end_date}}',
                '{{institute_name}}',
                '{{institute_address}}',
                '{{institute_phone}}',
                '{{institute_email}}',
                '{{institute_website}}',
                '{{attendance_status}}',
                '{{attendance_date}}',
                '{{attendance_percentage}}',
                '{{live_class_title}}',
                '{{live_class_date}}',
                '{{live_class_time}}',
                '{{referral_code}}',
                '{{referral_count}}',
                '{{referral_rewards}}',
                '{{custom_field_1}}',
                '{{custom_field_2}}',
            ],
            announcements: [
                ...baseVariables,
                '{{name}}',
                '{{student_name}}',
                '{{email}}',
                '{{student_email}}',
                '{{institute_name}}',
                '{{institute_address}}',
                '{{institute_phone}}',
                '{{institute_email}}',
                '{{institute_website}}',
            ],
            'attendance-report': [
                ...baseVariables,
                '{{name}}',
                '{{student_name}}',
                '{{email}}',
                '{{student_email}}',
                '{{course_name}}',
                '{{batch_name}}',
                '{{attendance_status}}',
                '{{attendance_date}}',
                '{{attendance_percentage}}',
                '{{live_class_title}}',
                '{{live_class_date}}',
                '{{live_class_time}}',
                '{{institute_name}}',
                '{{institute_address}}',
                '{{institute_phone}}',
            ],
            'referral-settings': [
                ...baseVariables,
                '{{name}}',
                '{{student_name}}',
                '{{email}}',
                '{{student_email}}',
                '{{referral_code}}',
                '{{referral_count}}',
                '{{referral_rewards}}',
                '{{referral_bonus}}',
                '{{referral_status}}',
                '{{referral_benefits}}',
                '{{institute_name}}',
                '{{institute_address}}',
                '{{institute_phone}}',
            ],
        };

        return contextVariables[context] || baseVariables;
    }
}

// Export singleton instance
export const studentDataEnrichmentService = new StudentDataEnrichmentService();
