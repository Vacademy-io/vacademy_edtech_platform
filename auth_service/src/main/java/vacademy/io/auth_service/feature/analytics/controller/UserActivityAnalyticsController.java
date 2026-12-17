package vacademy.io.auth_service.feature.analytics.controller;

import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.common.auth.dto.UserActivityAnalyticsDto;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserActivityTrackingService;

@RestController
@RequestMapping("/auth-service/v1/analytics")
public class UserActivityAnalyticsController {

        @Autowired
        private UserActivityTrackingService userActivityTrackingService;

        @Autowired
        private UserAccountAccessGuard accessGuard;

        /** Who was active and when, by name: for staff of that institute. */
        private UserActivityAnalyticsDto analyticsFor(String instituteId, CustomUserDetails user) {
                accessGuard.requireWorksIn(user, instituteId);
                return userActivityTrackingService.getInstituteAnalytics(instituteId);
        }

        /**
         * Get comprehensive user activity analytics for an institute
         */
        @GetMapping("/user-activity")
        public ResponseEntity<UserActivityAnalyticsDto> getUserActivityAnalytics(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);
                return ResponseEntity.ok(analytics);
        }

        /**
         * Get real-time active users count
         */
        @GetMapping("/active-users/real-time")
        public ResponseEntity<Long> getRealTimeActiveUsers(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {
                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);
                return ResponseEntity.ok(analytics.getCurrentlyActiveUsers());
        }

        /**
         * Get active users in different time ranges
         */
        @GetMapping("/active-users")
        public ResponseEntity<ActiveUsersResponse> getActiveUsers(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);
                ActiveUsersResponse response = ActiveUsersResponse.builder()
                                .currentlyActive(analytics.getCurrentlyActiveUsers())
                                .last5Minutes(analytics.getActiveUsersLast5Minutes())
                                .lastHour(analytics.getActiveUsersLastHour())
                                .last24Hours(analytics.getActiveUsersLast24Hours())
                                .build();

                return ResponseEntity.ok(response);
        }

        /**
         * Get today's activity summary
         */
        @GetMapping("/activity/today")
        public ResponseEntity<TodayActivityResponse> getTodayActivity(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);

                TodayActivityResponse response = TodayActivityResponse.builder()
                                .uniqueActiveUsers(analytics.getTodayUniqueActiveUsers())
                                .totalSessions(analytics.getTodayTotalSessions())
                                .totalApiCalls(analytics.getTodayTotalApiCalls())
                                .totalActivityTimeMinutes(analytics.getTodayTotalActivityTimeMinutes())
                                .averageSessionDurationMinutes(analytics.getAverageSessionDurationMinutes())
                                .peakActivityHour(analytics.getPeakActivityHour())
                                .build();

                return ResponseEntity.ok(response);
        }

        /**
         * Get service usage statistics
         */
        @GetMapping("/service-usage")
        public ResponseEntity<ServiceUsageResponse> getServiceUsage(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);

                ServiceUsageResponse response = ServiceUsageResponse.builder()
                                .mostUsedServices(analytics.getMostUsedServices())
                                .serviceUsageStats(analytics.getServiceUsageStats())
                                .build();

                return ResponseEntity.ok(response);
        }

        /**
         * Get user engagement trends
         */
        @GetMapping("/engagement/trends")
        public ResponseEntity<EngagementTrendsResponse> getEngagementTrends(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);

                EngagementTrendsResponse response = EngagementTrendsResponse.builder()
                                .dailyActivityTrend(analytics.getDailyActivityTrend())
                                .deviceUsageStats(analytics.getDeviceUsageStats())
                                .hourlyActivity(analytics.getHourlyActivity())
                                .build();

                return ResponseEntity.ok(response);
        }

        /**
         * Get most active users
         */
        @GetMapping("/users/most-active")
        public ResponseEntity<MostActiveUsersResponse> getMostActiveUsers(
                        @RequestParam("instituteId") String instituteId,
                        @RequestParam(value = "limit", defaultValue = "10") int limit,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);

                MostActiveUsersResponse response = MostActiveUsersResponse.builder()
                                .mostActiveUsers(analytics.getMostActiveUsers().stream()
                                                .limit(limit)
                                                .toList())
                                .build();

                return ResponseEntity.ok(response);
        }

        /**
         * Get currently active users with detailed information
         */
        @GetMapping("/users/currently-active")
        public ResponseEntity<CurrentlyActiveUsersResponse> getCurrentlyActiveUsers(
                        @RequestParam("instituteId") String instituteId,
                        @RequestAttribute("user") CustomUserDetails user) {

                UserActivityAnalyticsDto analytics = analyticsFor(instituteId, user);

                CurrentlyActiveUsersResponse response = CurrentlyActiveUsersResponse.builder()
                                .totalActiveUsers(analytics.getCurrentlyActiveUsers())
                                .activeUsersList(analytics.getCurrentlyActiveUsersList())
                                .build();

                return ResponseEntity.ok(response);
        }

        // Response DTOs
        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class ActiveUsersResponse {
                private Long currentlyActive;
                private Long last5Minutes;
                private Long lastHour;
                private Long last24Hours;
        }

        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class TodayActivityResponse {
                private Long uniqueActiveUsers;
                private Long totalSessions;
                private Long totalApiCalls;
                private Long totalActivityTimeMinutes;
                private Double averageSessionDurationMinutes;
                private Integer peakActivityHour;
        }

        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class ServiceUsageResponse {
                private java.util.List<String> mostUsedServices;
                private java.util.List<UserActivityAnalyticsDto.ServiceUsageDto> serviceUsageStats;
        }

        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class EngagementTrendsResponse {
                private java.util.List<UserActivityAnalyticsDto.DailyActivityTrendDto> dailyActivityTrend;
                private java.util.List<UserActivityAnalyticsDto.DeviceUsageDto> deviceUsageStats;
                private java.util.List<UserActivityAnalyticsDto.HourlyActivityDto> hourlyActivity;
        }

        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class MostActiveUsersResponse {
                private java.util.List<UserActivityAnalyticsDto.ActiveUserDto> mostActiveUsers;
        }

        @lombok.Data
        @lombok.Builder
        @lombok.NoArgsConstructor
        @lombok.AllArgsConstructor
        public static class CurrentlyActiveUsersResponse {
                private Long totalActiveUsers;
                private java.util.List<UserActivityAnalyticsDto.CurrentlyActiveUserDto> activeUsersList;
        }
}