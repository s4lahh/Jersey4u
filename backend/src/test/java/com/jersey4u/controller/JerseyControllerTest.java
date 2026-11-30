package com.jersey4u.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jersey4u.model.Jersey;
import com.jersey4u.service.JerseyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class JerseyControllerTest {

    private MockMvc mockMvc;

    @Mock
    private JerseyService jerseyService;

    @InjectMocks
    private JerseyController jerseyController;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private Jersey sampleJersey;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(jerseyController).build();

        sampleJersey = new Jersey();
        sampleJersey.setId(1L);
        sampleJersey.setName("FC Barcelona Home Kit");
        sampleJersey.setTeam("FC Barcelona");
        sampleJersey.setLeague("La Liga");
        sampleJersey.setSeason("24/25");
        sampleJersey.setPrice(new BigDecimal("899.00"));
        sampleJersey.setInStock(true);
    }

    @Test
    @DisplayName("GET /api/jerseys returns list of jerseys with HTTP 200")
    void testGetAllJerseys_ReturnsOk() throws Exception {
        when(jerseyService.getAllJerseys()).thenReturn(List.of(sampleJersey));

        mockMvc.perform(get("/api/jerseys"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("FC Barcelona Home Kit"))
                .andExpect(jsonPath("$[0].team").value("FC Barcelona"));

        verify(jerseyService, times(1)).getAllJerseys();
    }

    @Test
    @DisplayName("GET /api/jerseys/{id} returns jersey when ID exists")
    void testGetJerseyById_Success() throws Exception {
        when(jerseyService.getJerseyById(1L)).thenReturn(Optional.of(sampleJersey));

        mockMvc.perform(get("/api/jerseys/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.team").value("FC Barcelona"))
                .andExpect(jsonPath("$.inStock").value(true));

        verify(jerseyService, times(1)).getJerseyById(1L);
    }

    @Test
    @DisplayName("GET /api/jerseys/{id} returns HTTP 404 when ID does not exist")
    void testGetJerseyById_NotFound() throws Exception {
        when(jerseyService.getJerseyById(999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/jerseys/999"))
                .andExpect(status().isNotFound());

        verify(jerseyService, times(1)).getJerseyById(999L);
    }

    @Test
    @DisplayName("POST /api/jerseys creates kit and returns HTTP 201")
    void testCreateJersey_Success() throws Exception {
        when(jerseyService.saveJersey(any(Jersey.class))).thenReturn(sampleJersey);

        mockMvc.perform(post("/api/jerseys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(sampleJersey)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("FC Barcelona Home Kit"));

        verify(jerseyService, times(1)).saveJersey(any(Jersey.class));
    }

    @Test
    @DisplayName("PATCH /api/jerseys/{id}/toggle-stock toggles stock state")
    void testToggleStock_Success() throws Exception {
        sampleJersey.setInStock(false);
        when(jerseyService.toggleStock(1L)).thenReturn(sampleJersey);

        mockMvc.perform(patch("/api/jerseys/1/toggle-stock"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inStock").value(false));

        verify(jerseyService, times(1)).toggleStock(1L);
    }
}
