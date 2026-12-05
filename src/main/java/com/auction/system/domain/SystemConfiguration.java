package com.auction.system.domain;

import jakarta.persistence.*;
import java.io.Serial;
import java.io.Serializable;

/** Entity map bảng có sẵn `system_configuration` (khóa {@code config_key}, giá trị dạng chuỗi). */
@Entity
@Table(name = "system_configuration")
public class SystemConfiguration implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(name = "config_key", length = 100, nullable = false)
    private String configKey;

    @Column(name = "config_value", length = 500, nullable = false)
    private String configValue;

    public SystemConfiguration() {}

    public SystemConfiguration(String configKey, String configValue) {
        this.configKey = configKey;
        this.configValue = configValue;
    }

    public String getConfigKey() {
        return configKey;
    }

    public void setConfigKey(String configKey) {
        this.configKey = configKey;
    }

    public String getConfigValue() {
        return configValue;
    }

    public void setConfigValue(String configValue) {
        this.configValue = configValue;
    }
}
