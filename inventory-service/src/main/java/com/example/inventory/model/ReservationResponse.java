package com.example.inventory.model;

public class ReservationResponse {
    private String status;

    public ReservationResponse() {
    }

    public ReservationResponse(String status) {
        this.status = status;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
