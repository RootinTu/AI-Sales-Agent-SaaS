ALTER TABLE ai_model_configuration
    ADD COLUMN IF NOT EXISTS encrypted_agent_access_key text,
    ADD COLUMN IF NOT EXISTS encrypted_agent_secret_key text,
    ADD COLUMN IF NOT EXISTS agent_models_synced_at timestamptz;
