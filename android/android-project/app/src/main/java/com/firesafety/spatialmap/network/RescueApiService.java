package com.firesafety.spatialmap.network;

import java.util.List;

import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.POST;
import retrofit2.http.Path;

/**
 * 연암소방대 FastAPI 백엔드 서버 RESTful API 인터페이스 (Retrofit2)
 * - 기본 포트: 8000 (http://<서버IP>:8000)
 * - MDM 단말 인가 헤더: X-Terminal-Id (예: TAB-HQ-001, TAB-RESCUE-002, EDGE-CAM-01)
 */
public interface RescueApiService {

    // 1. 3단계 보안 로그인 및 JWT 발급
    @POST("/api/v1/auth/login")
    Call<ApiModels.LoginResponse> login(
            @Header("X-Terminal-Id") String terminalId,
            @Body ApiModels.LoginRequest body
    );

    // 2. 단말기 MDM 인가 상태 점검
    @GET("/api/v1/auth/terminal/check")
    Call<Void> checkTerminal(
            @Header("X-Terminal-Id") String terminalId
    );

    // 3. [관제 UI용] 실내 지도 초기화 데이터(위치, 궤적, 위험 마커) 통합 조회
    @GET("/api/v1/missions/{id}/map-state")
    Call<ApiModels.MapStateResponse> getMapState(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    // 4. [관제 UI용] Gemma 3 4B 프레임 분석 이력 타임라인 조회
    @GET("/api/v1/missions/{id}/ai-assessments")
    Call<List<ApiModels.PoiMarkerDto>> getAiAssessments(
            @Header("Authorization") String bearerToken,
            @Path("id") int missionId
    );

    // 5. [수집 계층] 단일 프레임 객체/센서 JSON 선저장 및 분석 (Save-First)
    @POST("/api/v1/missions/{id}/telemetry/raw")
    Call<ApiModels.TelemetryResponse> sendRawTelemetry(
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Body ApiModels.TelemetryPayload payload
    );

    // 6. [수집 계층] 외장 SSD 세션 다중 프레임(JSON 배열) 일괄 등록
    @POST("/api/v1/missions/{id}/telemetry/batch")
    Call<List<ApiModels.TelemetryResponse>> sendBatchTelemetry(
            @Header("X-Terminal-Id") String terminalId,
            @Path("id") int missionId,
            @Body List<ApiModels.TelemetryPayload> batchPayloads
    );
}
