package com.example.rescueai;

import com.google.gson.JsonObject;

import java.util.List;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;
import retrofit2.http.PUT;
import retrofit2.http.Path;
import retrofit2.http.Query;

/**
 * 연암소방대 FastAPI 백엔드 서버 RESTful API 인터페이스
 */
public interface RescueApiService {

    @POST("/api/v1/auth/login")
    Call<ApiModels.LoginResponse> login(
            @Header("X-Terminal-Id") String terminalId,
            @Body ApiModels.LoginRequest body
    );

    @GET("/api/v1/auth/terminal/check")
    Call<Void> checkTerminal(
            @Header("X-Terminal-Id") String terminalId
    );

    @GET("/api/v1/missions/{id}/map-state?current_only=true")
    Call<ApiModels.MapStateResponse> getMapState(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    /** 진행 중인 작전 목록 (작전 고르기) */
    @GET("/api/v1/missions/active")
    Call<List<ApiModels.MissionDto>> getActiveMissions(
            @Header("Authorization") String bearerToken
    );

    @GET("/api/v1/missions/{id}/ai-assessments")
    Call<List<JsonObject>> getAiAssessments(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    /** 실시간 공간지도 (명세 10.4.4). null 쿼리는 보내지 않음: floor=그 층만, since_seq=끊긴 구간 보충 */
    @GET("/api/v1/missions/{id}/live?current_only=true")
    Call<LiveMapModels.LiveState> getLiveState(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Query("session_id") Integer sessionId,
            @Query("floor") Integer floor,
            @Query("since_seq") Integer sinceSeq
    );

    /** [현장 설정 1] 건물 외곽선·층수 (명세 10.4.1) */
    @PUT("/api/v1/missions/{id}/live/building")
    Call<JsonObject> putBuilding(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Body LiveMapModels.BuildingIn body
    );

    /** [현장 설정 2] 진입점(외곽선 위 대원 위치)·방향·층 찍기. 새 submap이 생기면 같은 방법으로 다시 (명세 10.4.2) */
    @POST("/api/v1/missions/{id}/live/sessions/{sid}/alignment")
    Call<JsonObject> postAlignment(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Path("sid") int sessionId,
            @Body LiveMapModels.AlignmentIn body
    );

    /** 구조 완료: 그 마커와 주변의 같은 종류 마커를 지도에서 숨김 (서버 기록은 남음) */
    @POST("/api/v1/missions/{id}/live/markers/{aid}/resolve")
    Call<JsonObject> resolveMarker(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Path("aid") int assessmentId,
            @Query("undo") boolean undo
    );

    /** [현장 설정 3] 층 바꾸기 — 대원 무전 보고 후 (명세 10.4.3) */
    @POST("/api/v1/missions/{id}/live/sessions/{sid}/floor")
    Call<JsonObject> postFloor(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId,
            @Path("sid") int sessionId,
            @Body LiveMapModels.FloorIn body
    );

    @POST("/api/v1/missions/{id}/telemetry/raw")
    Call<ApiModels.TelemetryResponse> sendRawTelemetry(
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Body ApiModels.TelemetryPayload payload
    );

    @POST("/api/v1/missions/{id}/telemetry/batch")
    Call<List<ApiModels.TelemetryResponse>> sendBatchTelemetry(
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Body List<ApiModels.TelemetryPayload> batchPayloads
    );
}