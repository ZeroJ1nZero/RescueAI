package com.example.rescueai;

import java.util.List;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;
import retrofit2.http.Path;
import retrofit2.http.Query;

/**
 * 연암소방대 FastAPI 백엔드 API 인터페이스 (미션 2 개발 패키지 4장 & API 명세 v4.1)
 * - 모든 인증 API는 Authorization: Bearer <token> 과 X-Terminal-Id 헤더를 함께 전송합니다.
 */
public interface RescueApiService {

    @GET("/api/v1/auth/terminal/check")
    Call<ApiModels.TerminalCheckResponse> checkTerminal(
            @Header("X-Terminal-Id") String terminalId
    );

    @POST("/api/v1/auth/login")
    Call<ApiModels.LoginResponse> login(
            @Header("X-Terminal-Id") String terminalId,
            @Body ApiModels.LoginRequest body
    );

    @GET("/api/v1/missions/active")
    Call<List<ApiModels.MissionSummary>> getActiveMissions(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId
    );

    @GET("/api/v1/missions/{id}/session-maps")
    Call<List<ApiModels.SessionMapSummary>> listSessionMaps(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId
    );

    @GET("/api/v1/missions/{id}/session-maps/{session_map_id}")
    Call<ApiModels.SessionMapDetail> getSessionMapDetail(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Path("session_map_id") int sessionMapId,
            @Query("max_points") int maxPoints,
            @Query("min_hits") int minHits
    );

    @GET("/api/v1/missions/{id}/session-maps/{session_map_id}/alignment")
    Call<ApiModels.MapAlignment> getSessionMapAlignment(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Path("session_map_id") int sessionMapId
    );

    @GET("/api/v1/missions/{id}/ai-assessments")
    Call<List<ApiModels.AiAssessmentDto>> getAiAssessments(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Query("limit") int limit
    );

    @GET("/api/v1/missions/{id}/map-state")
    Call<ApiModels.MapStateResponse> getMapState(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId
    );

    @GET("/api/v1/buildings/{id}")
    Call<ApiModels.BuildingResponse> getBuilding(
            @Header("Authorization") String bearerToken,
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int buildingId
    );
}