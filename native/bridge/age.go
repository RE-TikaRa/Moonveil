package main

import (
	"bytes"
	"errors"
	"io"

	"filippo.io/age"
	"filippo.io/age/armor"
)

func newIdentity(hybrid bool) ([]byte, error) {
	var secret, public string
	if hybrid {
		identity, err := age.GenerateHybridIdentity()
		if err != nil {
			return nil, err
		}
		secret, public = identity.String(), identity.Recipient().String()
	} else {
		identity, err := age.GenerateX25519Identity()
		if err != nil {
			return nil, err
		}
		secret, public = identity.String(), identity.Recipient().String()
	}
	return []byte("# public key: " + public + "\n" + secret + "\n"), nil
}

func publicKeys(key []byte) ([]byte, error) {
	identities, err := age.ParseIdentities(bytes.NewReader(key))
	if err != nil {
		return nil, err
	}
	var keys bytes.Buffer
	for _, identity := range identities {
		switch id := identity.(type) {
		case *age.HybridIdentity:
			keys.WriteString(id.Recipient().String())
		case *age.X25519Identity:
			keys.WriteString(id.Recipient().String())
		default:
			return nil, errors.New("unsupported age identity")
		}
		keys.WriteByte('\n')
	}
	return bytes.TrimSpace(keys.Bytes()), nil
}

func encryptConfig(data, key []byte) ([]byte, error) {
	recipients, err := age.ParseRecipients(bytes.NewReader(key))
	if err != nil {
		return nil, err
	}
	var out bytes.Buffer
	writer, err := age.Encrypt(&out, recipients...)
	if err != nil {
		return nil, err
	}
	if _, err = writer.Write(data); err != nil {
		return nil, err
	}
	if err = writer.Close(); err != nil {
		return nil, err
	}
	return out.Bytes(), nil
}

func decryptConfig(data, key []byte) ([]byte, error) {
	identities, err := age.ParseIdentities(bytes.NewReader(key))
	if err != nil {
		return nil, err
	}
	var input io.Reader = bytes.NewReader(data)
	if bytes.HasPrefix(data, []byte(armor.Header)) {
		input = armor.NewReader(input)
	}
	reader, err := age.Decrypt(input, identities...)
	if err != nil {
		return nil, err
	}
	return io.ReadAll(reader)
}
