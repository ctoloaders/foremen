package com.foremen.service.gdriveimport.roomtype;

/** A detector answer for one name: a catalogue {@code code} and a confidence in [0, 1]. Not trusted until validated. */
public record Detected(String code, double confidence) {}
