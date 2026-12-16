package store

import "github.com/golang-migrate/migrate/v4"

// MigrateDownOne lùi một migration, dùng để kiểm tra bản down.
func (s *Store) MigrateDownOne() error {
	return withMigrate(s.Pool, func(m *migrate.Migrate) error { return m.Steps(-1) })
}

// MigrateUp chạy lại mọi migration.
func (s *Store) MigrateUp() error { return migrateUp(s.Pool) }
