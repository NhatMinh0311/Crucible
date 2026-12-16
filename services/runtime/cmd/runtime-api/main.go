// Chương trình runtime-api của module M1 (CR-MOD-M1 mục 2).
package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"sync"
	"syscall"
	"time"

	"github.com/NhatMinh0311/crucible/services/runtime/internal/auth"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/capacity"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/config"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/driver/docker"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/events"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/httpapi"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/quota"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/reservation"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/session"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/store"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/terminal"
	"github.com/NhatMinh0311/crucible/services/runtime/internal/trace"
)

func main() {
	// Image distroless không có shell hay curl; healthcheck của compose gọi chính chương trình.
	if len(os.Args) > 1 && os.Args[1] == "healthcheck" {
		os.Exit(healthcheck())
	}
	log := slog.New(trace.LogHandler{Handler: slog.NewJSONHandler(os.Stdout, nil)})
	slog.SetDefault(log)
	if err := run(log); err != nil {
		log.Error("runtime-api dừng vì lỗi", "err", err)
		os.Exit(1)
	}
}

func healthcheck() int {
	port := os.Getenv("PORT")
	if port == "" {
		port = "8081"
	}
	c := http.Client{Timeout: 2 * time.Second}
	res, err := c.Get("http://127.0.0.1:" + port + "/healthz")
	if err != nil || res.StatusCode != http.StatusOK {
		return 1
	}
	return 0
}

func run(log *slog.Logger) error {
	cfg, err := config.Load()
	if err != nil {
		return fmt.Errorf("cấu hình: %w", err)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	st, err := store.Open(ctx, cfg.DBURL)
	if err != nil {
		return err
	}
	defer st.Close()
	if cfg.MirrorContainer == "" {
		// Không phải lỗi trên máy phát triển, nhưng trên môi trường chuẩn là cấu hình thiếu: phiên mirror ra Internet.
		log.Warn("MIRROR_CONTAINER trống: phiên network mirror dùng mạng bridge ra Internet (chỉ dành cho máy phát triển)")
	}
	drv, err := docker.New(ctx, docker.Options{
		ToolsImage: cfg.ToolsImage, Runtime: cfg.SessionRuntime, SandboxOverhead: cfg.SandboxOverhead,
		MirrorContainer: cfg.MirrorContainer, MirrorNetwork: cfg.MirrorNetwork,
	}, log)
	if err != nil {
		return err
	}
	defer drv.Close()

	sessions := session.New(st, drv, log, session.Options{
		SetupTimeout: cfg.SetupTimeout, ProvisionTimeout: cfg.ProvisionTimeout,
		AllowedCapabilities: cfg.AllowedCapabilities, ImagePrefixes: cfg.ImagePrefixes, EventsSource: cfg.EventsSource,
		Costs:             capacity.Costs{Overhead: cfg.SandboxOverhead, Mirror: cfg.MirrorContainer != ""},
		LabReservedMemory: cfg.LabReservedMemory,
	})
	term := &terminal.Handler{Store: st, Sessions: sessions, Driver: drv, Events: events.Writer{Source: cfg.EventsSource},
		OriginPatterns: cfg.AllowedOrigins, Log: log}
	sessions.SetNotifier(term)

	quotas := &quota.Service{Store: st, Sessions: sessions}
	reservations := &reservation.Service{Store: st, Sessions: sessions, Driver: drv, ImagePrefixes: cfg.ImagePrefixes,
		AllowedCapabilities: cfg.AllowedCapabilities, Log: log}
	handler, err := httpapi.NewHandler(&httpapi.Server{Sessions: sessions, Quotas: quotas, Reservations: reservations,
		TerminalURL: cfg.TerminalPublicURL}, httpapi.Options{
		Authenticate: auth.Middleware(auth.NewVerifier(ctx, cfg.OIDCIssuer, cfg.OIDCJWKSURL, cfg.OIDCAudience)),
		Terminal:     term,
		Log:          log,
	})
	if err != nil {
		return err
	}

	bg, cancelBg := context.WithCancel(context.Background())
	var wg sync.WaitGroup
	relay := &events.Relay{Pool: st.Pool, URL: cfg.AMQPURL, Exchange: cfg.EventsExchange, Log: log}
	wg.Go(func() { relay.Run(bg) })
	consumer := &events.Consumer{Pool: st.Pool, URL: cfg.AMQPURL, Exchange: cfg.EventsExchange, Queue: "runtime.events",
		Handlers: reservations.Handlers(), Log: log}
	wg.Go(func() { consumer.Run(bg) })
	runErr := make(chan error, 1)
	wg.Go(func() { runErr <- sessions.Run(bg) })

	srv := &http.Server{Addr: fmt.Sprintf(":%d", cfg.Port), Handler: handler, ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout: 2 * time.Minute}
	srvErr := make(chan error, 1)
	go func() {
		log.Info("runtime-api lắng nghe", "port", cfg.Port, "driver", cfg.Driver)
		srvErr <- srv.ListenAndServe()
	}()

	select {
	case err = <-srvErr:
	case err = <-runErr:
	case <-ctx.Done():
	}
	log.Info("đang dừng runtime-api")
	term.Shutdown()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	_ = srv.Shutdown(shutdownCtx)
	cancelBg()
	wg.Wait()
	sessions.Wait()
	if errors.Is(err, http.ErrServerClosed) {
		return nil
	}
	return err
}
