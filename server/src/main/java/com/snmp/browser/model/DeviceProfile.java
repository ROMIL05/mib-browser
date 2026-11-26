package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entity representing an SNMP Device Connection Profile.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DeviceProfile
{

    private String id;

    private String name;

    private String host;

    private int port = 161;

    private String version = "v2c";

    private String community;

    private V3Config v3;

    private int timeoutMs = 3000;

    private int retries = 1;

    private Instant createdAt;

    private Instant updatedAt;

    public DeviceProfile()
    {
        this.id = UUID.randomUUID().toString();
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public DeviceProfile(String id, String name, String host, int port, String version,
                         String community, V3Config v3, int timeoutMs, int retries,
                         Instant createdAt, Instant updatedAt)
    {
        this.id = (id != null && !id.isBlank()) ? id : UUID.randomUUID().toString();
        this.name = name;
        this.host = host;
        this.port = (port > 0) ? port : 161;
        this.version = (version != null && !version.isBlank()) ? version : "v2c";
        this.community = community;
        this.v3 = v3;
        this.timeoutMs = (timeoutMs > 0) ? timeoutMs : 3000;
        this.retries = (retries >= 0) ? retries : 1;
        this.createdAt = (createdAt != null) ? createdAt : Instant.now();
        this.updatedAt = (updatedAt != null) ? updatedAt : Instant.now();
    }

    public SnmpTarget toSnmpTarget()
    {
        return new SnmpTarget(this.host, this.port, this.version, this.community, this.v3);
    }

    public DeviceProfile toMasked()
    {
        String maskedCommunity = (community != null && !community.isBlank()) ? "********" : null;
        V3Config maskedV3 = null;
        if (v3 != null)
        {
            maskedV3 = new V3Config(
                    v3.getSecurityName(),
                    v3.getSecurityLevel(),
                    v3.getAuthProtocol(),
                    (v3.getAuthPassword() != null && !v3.getAuthPassword().isBlank()) ? "********" : null,
                    v3.getPrivProtocol(),
                    (v3.getPrivPassword() != null && !v3.getPrivPassword().isBlank()) ? "********" : null,
                    v3.getContextName(),
                    v3.getEngineId()
            );
        }
        return new DeviceProfile(
                this.id, this.name, this.host, this.port, this.version,
                maskedCommunity, maskedV3, this.timeoutMs, this.retries,
                this.createdAt, this.updatedAt
        );
    }

    public DeviceProfile withUpdates(DeviceProfile update)
    {
        String updatedCommunity = (update.getCommunity() != null && !update.getCommunity().equals("********"))
                ? update.getCommunity()
                : this.community;

        V3Config updatedV3 = this.v3;
        if (update.getV3() != null)
        {
            String authPass = (update.getV3().getAuthPassword() != null && !update.getV3().getAuthPassword().equals("********"))
                    ? update.getV3().getAuthPassword()
                    : (this.v3 != null ? this.v3.getAuthPassword() : null);

            String privPass = (update.getV3().getPrivPassword() != null && !update.getV3().getPrivPassword().equals("********"))
                    ? update.getV3().getPrivPassword()
                    : (this.v3 != null ? this.v3.getPrivPassword() : null);

            updatedV3 = new V3Config(
                    update.getV3().getSecurityName(),
                    update.getV3().getSecurityLevel(),
                    update.getV3().getAuthProtocol(),
                    authPass,
                    update.getV3().getPrivProtocol(),
                    privPass,
                    update.getV3().getContextName(),
                    update.getV3().getEngineId()
            );
        }

        return new DeviceProfile(
                this.id,
                update.getName() != null ? update.getName() : this.name,
                update.getHost() != null ? update.getHost() : this.host,
                update.getPort() > 0 ? update.getPort() : this.port,
                update.getVersion() != null ? update.getVersion() : this.version,
                updatedCommunity,
                updatedV3,
                update.getTimeoutMs() > 0 ? update.getTimeoutMs() : this.timeoutMs,
                update.getRetries() >= 0 ? update.getRetries() : this.retries,
                this.createdAt,
                Instant.now()
        );
    }

    // Getters and Setters
    public String getId()
    {
        return id;
    }

    public void setId(String id)
    {
        this.id = id;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public String getHost()
    {
        return host;
    }

    public void setHost(String host)
    {
        this.host = host;
    }

    public int getPort()
    {
        return port;
    }

    public void setPort(int port)
    {
        this.port = port;
    }

    public String getVersion()
    {
        return version;
    }

    public void setVersion(String version)
    {
        this.version = version;
    }

    public String getCommunity()
    {
        return community;
    }

    public void setCommunity(String community)
    {
        this.community = community;
    }

    public V3Config getV3()
    {
        return v3;
    }

    public void setV3(V3Config v3)
    {
        this.v3 = v3;
    }

    public int getTimeoutMs()
    {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs)
    {
        this.timeoutMs = timeoutMs;
    }

    public int getRetries()
    {
        return retries;
    }

    public void setRetries(int retries)
    {
        this.retries = retries;
    }

    public Instant getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt)
    {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt()
    {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt)
    {
        this.updatedAt = updatedAt;
    }

    @Override
    public boolean equals(Object o)
    {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DeviceProfile that = (DeviceProfile) o;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(id);
    }

}
