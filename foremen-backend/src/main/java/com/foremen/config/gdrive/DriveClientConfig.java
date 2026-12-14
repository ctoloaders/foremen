package com.foremen.config.gdrive;

import com.foremen.service.gdriveimport.DisabledDriveClient;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GoogleDriveClient;
import com.foremen.service.gdriveimport.StubDriveClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * FOR-05-04b - selects the {@link DriveClient}: the stub when {@code drive-stub} is set (docker
 * profile), the Google client when the import is enabled, otherwise the disabled client so the
 * application starts without Drive credentials.
 */
@Configuration
public class DriveClientConfig {

    @Bean
    public DriveClient driveClient(GdriveImportProperties props) {
        if (props.driveStub()) {
            return new StubDriveClient(props.driveStubPattern());
        }
        if (props.enabled()) {
            return new GoogleDriveClient(props);
        }
        return new DisabledDriveClient();
    }
}
