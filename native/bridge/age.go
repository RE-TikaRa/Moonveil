package main

import (
	"bytes"
	"io"

	"filippo.io/age"
	"filippo.io/age/armor"
)

func newIdentity() ([]byte, error) {
	identity, err := age.GenerateHybridIdentity()
	if err != nil {
		return nil, err
	}
	return []byte("# public key: " + identity.Recipient().String() + "\n" + identity.String() + "\n"), nil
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
