use brivexa_agent::{AgentConfig, AgentRuntime};
use clap::Parser;
use std::sync::Arc;
use tokio::sync::watch;

#[derive(Debug, Parser)]
#[command(name = "brivexa-agent", about = "Brivexa local background controller agent")]
struct Cli {
    #[arg(long, default_value_t = 42580)]
    tcp_port: u16,
    #[arg(long, default_value_t = 42581)]
    udp_port: u16,
    #[arg(long, default_value_t = 26760)]
    dsu_port: u16,
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| "info".into()),
        )
        .init();

    let cli = Cli::parse();
    let cfg = AgentConfig {
        tcp_port: cli.tcp_port,
        udp_port: cli.udp_port,
        dsu_port: cli.dsu_port,
        ..AgentConfig::default()
    };

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    let ctrl_c_tx = shutdown_tx.clone();
    tokio::spawn(async move {
        let _ = tokio::signal::ctrl_c().await;
        let _ = ctrl_c_tx.send(true);
    });

    let runtime = Arc::new(AgentRuntime::new(cfg));
    runtime.run_until_shutdown(shutdown_tx, shutdown_rx).await?;
    Ok(())
}
