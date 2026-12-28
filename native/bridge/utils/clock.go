package utils

import (
	"sync/atomic"
	"time"
)

// Reassigning time.Local would race with running connections.
var localZone atomic.Pointer[time.Location]

func SetTimeZone(name string, offset int) {
	zone, err := time.LoadLocation(name)
	if err != nil {
		zone = time.FixedZone(name, offset)
	}
	localZone.Store(zone)
}

func LocalTime() time.Time {
	return time.Now().In(localZone.Load())
}
