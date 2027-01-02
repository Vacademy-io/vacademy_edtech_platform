package vacademy.io.common.auth.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Keeps {@code users.password_hash} encrypted at rest; see {@link StoredPasswordCipher}. */
@Converter
public class StoredPasswordConverter implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String value) {
        return StoredPasswordCipher.current().toStored(value);
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        return StoredPasswordCipher.current().fromStored(stored);
    }
}
