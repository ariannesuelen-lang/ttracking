package com.monitoramento.ttracking.repository;

import com.monitoramento.ttracking.model.DeviceState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DeviceStateRepository extends JpaRepository<DeviceState, String> {

    Optional<DeviceState> findByDeviceId(String deviceId);

    List<DeviceState> findAllByOrderByDeviceIdAsc();
}
