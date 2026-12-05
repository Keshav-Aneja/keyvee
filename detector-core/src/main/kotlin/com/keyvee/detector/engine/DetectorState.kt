package com.keyvee.detector.engine

enum class DetectorState {
    DISARMED,
    ARMED_IDLE,
    ANALYZING_W1,
    ANALYZING_W2,
    DECIDED,
    COOLDOWN
}
