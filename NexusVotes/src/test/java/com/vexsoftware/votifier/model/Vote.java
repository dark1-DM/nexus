package com.vexsoftware.votifier.model;

public class Vote {

    private final String user;
    private final String service;
    private final String address;
    private final String time;

    public Vote(String user, String service, String address, String time) {
        this.user = user;
        this.service = service;
        this.address = address;
        this.time = time;
    }

    public String getUsername() {
        return user;
    }

    public String getServiceName() {
        return service;
    }

    public String getAddress() {
        return address;
    }

    public String getTimeStamp() {
        return time;
    }
}
